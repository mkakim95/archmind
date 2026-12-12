package kz.kazdream.archmind.indexing.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.analysis.java.JavaEventDataFileAnalyzer;
import kz.kazdream.archmind.analysis.java.SpringConfigurationFileAnalyzer;
import kz.kazdream.archmind.indexing.application.AnalyzerPipeline;
import kz.kazdream.archmind.indexing.domain.IndexingJob;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext;
import kz.kazdream.archmind.indexing.domain.technology.FileTechnologyDetection;
import kz.kazdream.archmind.knowledge.application.port.out.KnowledgeWriteOperations;
import kz.kazdream.archmind.llm.EmbeddingProperties;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.ObjectMapper;

class JdbcAnalysisContextIT extends IndexDatabase {
    private final JdbcIndexingAnalysisContextStore contexts = new JdbcIndexingAnalysisContextStore(jdbc);
    private final AnalyzerPipeline pipeline = new AnalyzerPipeline(List.of(
            new JavaEventDataFileAnalyzer(), new SpringConfigurationFileAnalyzer()));

    @Test
    void jointEvidenceFollowsTheOwnerAndEverySurvivingSourceOnRefresh() {
        tx.executeWithoutResult(status -> jobs.accept(incremental(A, B), Instant.now()));
        var job = claim();
        UUID repo = job.repositoryId();
        var listener = file(repo, "Consumer.java", """
                import org.springframework.kafka.annotation.KafkaListener;
                class Consumer {
                    @KafkaListener(topics="${events.resource.topic}")
                    void receive(String payload) {}
                }
                """);
        var config = file(repo, "application.properties", "# config\nevents.resource.topic=resource.changed");
        var conflict = file(repo, "application-prod.properties", "events.resource.topic=resource.other");
        var unrelated = file(repo, "Unrelated.java", "class Unrelated {}");

        try (var beans = new AnnotationConfigApplicationContext()) {
            beans.registerBean(JdbcClient.class, () -> jdbc);
            beans.registerBean(NamedParameterJdbcTemplate.class, () -> new NamedParameterJdbcTemplate(db));
            beans.scan("kz.kazdream.archmind.knowledge.infrastructure.persistence");
            beans.refresh();
            var files = new JdbcIndexingFileStore(jdbc, new ObjectMapper(), beans.getBean(KnowledgeWriteOperations.class));
            tx.executeWithoutResult(status -> {
                assertThat(contexts.requiresReconstruction(repo, pipeline.contextSignature())).isTrue();
                files.deletePath(service, repo, "src/example.txt", Instant.now());
                // An empty index has no persisted policy version to validate.
                assertThat(contexts.requiresReconstruction(repo, pipeline.contextSignature())).isTrue();
                write(job, files, pipeline.prepareContext(List.of(listener, config)), listener, config, unrelated);
                assertThat(contexts.requiresReconstruction(repo, pipeline.contextSignature())).isFalse();
                assertThat(contexts.requiresReconstruction(repo, "changed")).isTrue();
                assertThat(sources()).containsExactly("Consumer.java:3", "application.properties:2");

                var ambiguous = pipeline.mergeContext(contexts.loadAnalysisContext(repo, Set.of()),
                        pipeline.prepareContext(List.of(conflict)));
                assertThat(contexts.dependents(repo, Set.of(conflict.path()), ambiguous))
                        .containsExactlyInAnyOrder(listener.path(), config.path());
                write(job, files, ambiguous, listener, config, conflict);
                assertThat(sources()).isEmpty();

                var removed = Set.of(conflict.path());
                var unique = pipeline.mergeContext(contexts.loadAnalysisContext(repo, removed),
                        RepositoryAnalysisContext.empty());
                assertThat(contexts.dependents(repo, removed, unique))
                        .containsExactlyInAnyOrder(listener.path(), config.path());
                files.deletePath(service, repo, conflict.path(), Instant.now());
                write(job, files, unique, listener, config);
                assertThat(sources()).containsExactly("Consumer.java:3", "application.properties:2");

                files.deletePath(service, repo, listener.path(), Instant.now());
                contexts.linkOrigins(repo, Instant.now());
                assertThat(sources()).isEmpty();
            });
        }
    }

    private List<String> sources() {
        return jdbc.sql("""
                SELECT e.file_path || ':' || e.start_line
                FROM architecture_relation_evidence link JOIN evidence e ON e.id = link.evidence_id
                WHERE e.retired_at IS NULL ORDER BY e.file_path
                """).query(String.class).list();
    }

    private void write(IndexingJob job, JdbcIndexingFileStore files, RepositoryAnalysisContext context,
                       IndexingFileInput... sources) {
        for (var file : sources) {
            var analysis = pipeline.analyze(file, context);
            files.replace(job, file, null, pipeline.parserVersion(file, context), analysis,
                    FileTechnologyDetection.empty(file.path()), EmbeddingProperties.APPROVED_MODEL, Instant.now());
            var indexed = files.findCurrent(job.repositoryId(), file.path()).orElseThrow();
            contexts.replace(indexed.id(), job.repositoryId(), analysis, pipeline.contextSignature());
        }
        contexts.linkOrigins(job.repositoryId(), Instant.now());
        files.removeUnsupportedFacts(service);
    }

    private IndexingFileInput file(UUID repo, String path, String content) {
        return new IndexingFileInput(service, repo, "main", path, B, content);
    }
}
