package kz.kazdream.archmind.indexing.application;

import java.time.Clock;
import kz.kazdream.archmind.indexing.application.port.out.IndexingAnalysisContextStore;
import kz.kazdream.archmind.indexing.application.port.out.IndexStage;
import kz.kazdream.archmind.indexing.application.port.out.IndexingFileStore;
import kz.kazdream.archmind.indexing.application.port.out.IndexingTechnologySummaryStore;
import kz.kazdream.archmind.indexing.domain.IndexingJob;
import kz.kazdream.archmind.indexing.domain.analysis.StagedReplacement;
import kz.kazdream.archmind.indexing.infrastructure.IndexingProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Service
public class IndexPublication {
    private final IndexStage stage;
    private final IndexingAnalysisContextStore contexts;
    private final IndexingFileStore files;
    private final IndexingTechnologySummaryStore summaries;
    private final ObjectMapper mapper;
    private final IndexingProperties properties;
    private final Clock clock;

    public IndexPublication(IndexStage stage, IndexingFileStore files, IndexingAnalysisContextStore contexts,
                            IndexingTechnologySummaryStore summaries,
                            ObjectMapper mapper, IndexingProperties properties, Clock clock) {
        this.stage = stage;
        this.files = files;
        this.contexts = contexts;
        this.summaries = summaries;
        this.mapper = mapper;
        this.properties = properties;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void apply(IndexingJob job) {
        stage.lockForPublication(job);
        replay(job, IndexStage.Action.DELETE);
        replay(job, IndexStage.Action.REPLACE);
        contexts.linkOrigins(job.repositoryId(), clock.instant());
        files.removeUnsupportedFacts(job.serviceId());
        summaries.recordTechnologySummary(job, clock.instant());
    }

    private void replay(IndexingJob job, IndexStage.Action action) {
        String cursor = "";
        while (true) {
            var page = stage.page(job.id(), job.claimToken(), action, cursor);
            if (page.isEmpty()) {
                return;
            }
            for (var row : page) {
                if (action == IndexStage.Action.DELETE) {
                    files.deletePath(job.serviceId(), job.repositoryId(), row.path(), clock.instant());
                } else {
                    var change = mapper.readValue(row.payloadJson(), StagedReplacement.class);
                    if (!row.path().equals(change.file().path())) {
                        throw new IllegalStateException("staged path mismatch");
                    }
                    var saved = files.replay(job, change, properties.embeddingModelIdentifier(), clock.instant());
                    contexts.replace(saved.indexedFileId(), job.repositoryId(), change.analysis(), change.contextSignature());
                }
                cursor = row.path();
            }
        }
    }
}
