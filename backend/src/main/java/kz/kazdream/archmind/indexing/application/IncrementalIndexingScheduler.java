package kz.kazdream.archmind.indexing.application;

import java.util.Objects;
import kz.kazdream.archmind.indexing.domain.IndexingJobRequest;
import kz.kazdream.archmind.indexing.domain.IndexingJobType;
import kz.kazdream.archmind.indexing.domain.IndexingTrigger;
import kz.kazdream.archmind.servicecatalog.application.CatalogServiceReference;
import kz.kazdream.archmind.servicecatalog.application.port.out.ManualFullReindexPort;
import kz.kazdream.archmind.source.application.SourceRepositoryClients;
import kz.kazdream.archmind.source.application.port.out.SourceChangeEventSink;
import kz.kazdream.archmind.source.application.port.out.SourceRepositoryClient;
import kz.kazdream.archmind.source.domain.RepositoryCoordinates;
import kz.kazdream.archmind.source.domain.SourceChangeEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class IncrementalIndexingScheduler implements SourceChangeEventSink, ManualFullReindexPort {

    private static final Logger LOGGER = LoggerFactory.getLogger(IncrementalIndexingScheduler.class);

    private final IndexingJobLifecycle lifecycle;
    private final SourceRepositoryClients clients;

    public IncrementalIndexingScheduler(
            IndexingJobLifecycle lifecycle, SourceRepositoryClients clients) {
        this.lifecycle = lifecycle;
        this.clients = clients;
    }

    @Override
    public void accept(SourceChangeEvent event) {
        IndexingJobType jobType = event.beforeSha() == null
                ? IndexingJobType.FULL
                : IndexingJobType.INCREMENTAL;
        var acceptance = lifecycle.accept(new IndexingJobRequest(
                event.serviceId(),
                event.provider(),
                event.projectId(),
                event.branch(),
                event.beforeSha(),
                event.afterSha(),
                jobType,
                IndexingTrigger.WEBHOOK,
                null,
                null));
        LOGGER.info(
                "Indexing job accepted service={} job={} provider={} branch={} commit={} scheduled={}",
                event.serviceId(),
                acceptance.job().id(),
                event.provider(),
                event.branch(),
                event.afterSha(),
                acceptance.scheduled());
    }

    @Override
    public ReindexReceipt request(CatalogServiceReference service) {
        Objects.requireNonNull(service, "service");
        if (!service.active()) {
            throw new IllegalStateException("inactive services cannot be reindexed");
        }
        RepositoryCoordinates repository = new RepositoryCoordinates(
                service.provider(), service.providerProjectId(), service.repositoryUrl());
        SourceRepositoryClient client = clients.forRepository(repository);
        var branch = client.getBranch(repository, service.indexedBranch());
        var commit = client.getCommit(repository, branch.headCommitSha());
        var acceptance = lifecycle.accept(new IndexingJobRequest(
                service.serviceId(),
                service.provider(),
                service.providerProjectId(),
                branch.name(),
                service.lastIndexedCommit(),
                commit.sha(),
                IndexingJobType.FULL,
                IndexingTrigger.MANUAL,
                commit.authoredAt(),
                commit.committedAt()));
        LOGGER.info(
                "Manual full reindex accepted service={} job={} provider={} branch={} commit={} scheduled={}",
                service.serviceId(),
                acceptance.job().id(),
                service.provider(),
                branch.name(),
                commit.sha(),
                acceptance.scheduled());
        return new ReindexReceipt(acceptance.job().id(), acceptance.scheduled());
    }
}
