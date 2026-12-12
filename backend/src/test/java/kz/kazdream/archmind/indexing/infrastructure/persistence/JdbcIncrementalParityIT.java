package kz.kazdream.archmind.indexing.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import kz.kazdream.archmind.indexing.application.IndexingJobLifecycle;
import kz.kazdream.archmind.indexing.application.SingleIndexingWorker;
import kz.kazdream.archmind.indexing.domain.*;
import kz.kazdream.archmind.servicecatalog.application.RegisterServiceCommand;
import kz.kazdream.archmind.servicecatalog.application.ServiceCatalogService;
import kz.kazdream.archmind.servicecatalog.application.port.out.SourceRepositoryValidationPort;
import kz.kazdream.archmind.source.application.SourceChangeDataService;
import kz.kazdream.archmind.source.domain.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(properties = {
    "spring.datasource.url=${FACT_TEST_DB_URL}", "spring.datasource.username=${FACT_TEST_DB_USER}",
    "spring.datasource.password=${FACT_TEST_DB_PASSWORD}", "archmind.indexing.initial-delay=1h",
    "archmind.linking.initial-delay=1h", "archmind.ai.embedding.initial-delay=1h"
})
@Transactional
class JdbcIncrementalParityIT {
    static final String A = "a".repeat(40), B = "b".repeat(40);
    static final String CONFIG = "src/main/resources/application.properties";
    static final String LISTENER = "src/main/java/Consumer.java";
    static final String OTHER = "src/main/java/Other.java";
    static final String JAVA = """
            import org.springframework.kafka.annotation.KafkaListener;
            class Consumer {
                @KafkaListener(topics = "${events.resource.topic}")
                void receive(String payload) {}
            }
            """;
    @Autowired ServiceCatalogService catalog;
    @Autowired IndexingJobLifecycle jobs;
    @Autowired SingleIndexingWorker worker;
    @Autowired JdbcClient jdbc;
    @Autowired PlatformTransactionManager transactions;
    @MockitoBean SourceRepositoryValidationPort validation;
    @MockitoBean SourceChangeDataService source;
    UUID service;
    final Set<String> reads = ConcurrentHashMap.newKeySet();

    @BeforeEach
    void register() {
        when(validation.validate(any())).thenReturn(
                SourceRepositoryValidationPort.RepositoryValidationResult.success("GitHub"));
        service = catalog.register(new RegisterServiceCommand("consumer-service", "GITHUB",
                "https://github.example/team/consumer-service", 817L, "main", null, true)).id();
    }

    @Test
    void switchingBackToTheOriginalBranchRebuildsItsRetiredChunks() {
        snapshot(A, Map.of(LISTENER, JAVA));
        index(null, A);
        catalog.changeActivation(service, false);
        for (String branch : List.of("other", "main")) {
            catalog.update(service, new kz.kazdream.archmind.servicecatalog.application.UpdateServiceCommand(
                    "consumer-service", "GITHUB", "https://github.example/team/consumer-service",
                    817L, branch, null, false));
            assertThat(catalog.get(service).lastIndexedCommit()).isNull();
        }
        catalog.changeActivation(service, true);
        var id = jobs.accept(new IndexingJobRequest(service, SourceProvider.GITHUB, 817L, "main", null,
                A, IndexingJobType.FULL, IndexingTrigger.MANUAL, null, Instant.now())).job().id();
        assertThat(worker.runOne()).isTrue();
        assertThat(jobs.find(id).orElseThrow().status()).isEqualTo(IndexingJobStatus.COMPLETED);
        assertThat(jdbc.sql("SELECT count(*) FROM active_code_chunk WHERE service_id = :id")
                .param("id", service).query(Integer.class).single()).isOne();
    }

    @Test
    void changedConfigurationReindexesOnlyItsConsumersAndMatchesCleanAnalysis() {
        var original = Map.of(CONFIG, "events.resource.topic=resource.changed.v1", LISTENER, JAVA, OTHER, "class Other {}");
        var target = Map.of(CONFIG, "events.resource.topic=resource.changed.v2", LISTENER, JAVA, OTHER, "class Other {}");
        snapshot(A, original);
        snapshot(B, target);
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            Object clean = status.createSavepoint();
            index(null, B);
            var expected = facts();
            assertThat(expected).anyMatch(row -> row.contains("resource.changed.v2"));
            status.rollbackToSavepoint(clean);
            index(null, A);
            reads.clear();
            change(B, CONFIG, target.get(CONFIG));
            index(A, B);
            assertThat(topics()).containsExactly("resource.changed.v2");
            assertThat(facts()).containsExactlyInAnyOrderElementsOf(expected);
            assertThat(reads).doesNotContain(OTHER);
            assertThat(jdbc.sql("""
                    SELECT DISTINCT e.file_path FROM architecture_node n
                    JOIN architecture_node_evidence l ON l.node_id = n.id
                    JOIN active_evidence e ON e.id = l.evidence_id
                    WHERE n.service_id = :service AND n.node_type = 'KAFKA_TOPIC' AND e.commit_sha = :sha
                    """).param("service", service).param("sha", B).query(String.class).list())
                    .containsExactlyInAnyOrder(CONFIG, LISTENER);
        });
    }

    private List<String> topics() {
        return jdbc.sql("SELECT name FROM fact_search_entry WHERE service_id = :service AND kind = 'KAFKA_TOPIC'")
                .param("service", service).query(String.class).list();
    }

    private List<String> facts() {
        return jdbc.sql("""
                SELECT concat_ws('|', n.node_type, n.stable_key, n.display_name, l.observed_attributes,
                                 e.file_path, e.start_line, e.end_line)
                FROM architecture_node n JOIN architecture_node_evidence l ON l.node_id = n.id
                JOIN active_evidence e ON e.id = l.evidence_id WHERE n.service_id = :service
                UNION ALL
                SELECT concat_ws('|', r.relation_type, r.stable_key, r.attributes, e.file_path, e.start_line, e.end_line)
                FROM architecture_relation r JOIN architecture_relation_evidence l ON l.relation_id = r.id
                JOIN active_evidence e ON e.id = l.evidence_id WHERE r.service_id = :service
                """).param("service", service).query(String.class).list();
    }

    private void snapshot(String sha, Map<String, String> files) {
        when(source.load(any(), eq(sha))).thenReturn(SourceRepositorySnapshot.streamed(
                new SourceCommit(sha, null, Instant.now()), List.copyOf(files.keySet()), path -> {
                    reads.add(path);
                    return files.get(path);
                }));
    }

    private void change(String sha, String path, String value) {
        var file = new SourceChangedFileContent(new SourceFileChange(
                value == null ? SourceChangeType.DELETED : SourceChangeType.MODIFIED, path, path), value);
        when(source.load(any(SourceChangeEvent.class))).thenAnswer(call -> new SourceChangeSet(
                call.getArgument(0), new SourceCommit(sha, null, Instant.now()), List.of(file)));
    }

    private void index(String before, String after) {
        var type = before == null ? IndexingJobType.FULL : IndexingJobType.INCREMENTAL;
        var id = jobs.accept(new IndexingJobRequest(service, SourceProvider.GITHUB, 817L, "main", before,
                after, type, IndexingTrigger.WEBHOOK, null, Instant.now())).job().id();
        assertThat(worker.runOne()).isTrue();
        assertThat(jobs.find(id).orElseThrow().status()).isEqualTo(IndexingJobStatus.COMPLETED);
    }
}
