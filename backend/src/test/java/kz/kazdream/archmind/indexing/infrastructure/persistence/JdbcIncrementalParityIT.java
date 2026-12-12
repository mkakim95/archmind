package kz.kazdream.archmind.indexing.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.doAnswer;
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
import kz.kazdream.archmind.operations.application.OperationsQuery;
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
    @Autowired OperationsQuery operations;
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
    void publicationHealthIsIndependentOfAnalyzerSupport() {
        snapshot(A, Map.of("docs/openapi.yaml", """
                openapi: 3.0.3
                paths:
                  /api/resources:
                    get:
                      operationId: listResources
                      responses:
                        '200':
                          description: OK
                """));
        index(null, A);
        assertThat(facts()).anyMatch(row -> row.contains("api:GET:/api/resources") && row.contains("docs/openapi.yaml"));
        assertThat(sample().publishedSha()).isEqualTo(A);

        snapshot(B, Map.of("example.unknown", "GET /api/resources"));
        jobs.accept(new IndexingJobRequest(service, SourceProvider.GITHUB, 817L, "main", A,
                B, IndexingJobType.FULL, IndexingTrigger.MANUAL, null, Instant.now()));
        assertThat(worker.runOne()).isTrue();
        assertThat(facts()).isEmpty();
        var row = sample();
        assertThat(row.publishedSha()).isEqualTo(B);
        assertThat(row.reasons()).contains("HEAD_UNKNOWN", "EMBEDDINGS_DISABLED");
    }

    private OperationsQuery.Item sample() {
        return operations.read(0, 100, Instant.now()).items().stream()
                .filter(item -> item.serviceId().equals(service)).findFirst().orElseThrow();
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

    @Test
    void changedClientBaseMatchesCleanAnalysisAndRetiresOldEvidence() {
        String client = """
                import org.springframework.cloud.openfeign.FeignClient;
                import org.springframework.web.bind.annotation.GetMapping;
                @FeignClient(name="remote", url="${resource.url}") interface Caller {
                    @GetMapping("/api/resources") String fetch();
                }
                """;
        String path = "src/main/java/Caller.java";
        String changed = "resource.url=https://gateway-service";
        snapshot(A, Map.of(path, client, CONFIG, "resource.url=https://previous", OTHER, "class Other {}"));
        snapshot(B, Map.of(path, client, CONFIG, changed, OTHER, "class Other {}"));
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            Object clean = status.createSavepoint();
            index(null, B);
            var expected = facts();
            assertThat(expected).anyMatch(row -> row.contains("HTTP_CLIENT_CALL") && row.contains("gateway-service"));
            status.rollbackToSavepoint(clean);
            index(null, A);
            reads.clear();
            change(B, CONFIG, changed, Map.of(path, client));
            index(A, B);
            assertThat(reads).doesNotContain(OTHER);
            assertThat(facts()).containsExactlyInAnyOrderElementsOf(expected);
            assertThat(jdbc.sql("""
                    SELECT DISTINCT e.file_path FROM architecture_node_evidence l
                    JOIN active_evidence e ON e.id = l.evidence_id
                    WHERE e.service_id = :service AND e.commit_sha = :sha
                        AND l.observed_attributes->>'kind' = 'HTTP_CLIENT_CALL'
                    """).param("service", service).param("sha", B).query(String.class).list())
                    .containsExactlyInAnyOrder(CONFIG, path);
        });
    }

    @Test
    void missingThenAddedAndRemovedPropertyCannotResolveFromTestSources() {
        snapshot(A, Map.of(LISTENER, JAVA, "src/test/java/Consumer.java", JAVA,
                "src/test/resources/application.properties", "events.resource.topic=resource.test"));
        index(null, A);
        assertThat(reads).containsOnly(LISTENER);
        assertThat(topics()).doesNotContain("resource.test");

        reads.clear();
        change(B, CONFIG, "events.resource.topic=resource.changed");
        index(A, B);
        assertThat(reads).containsExactlyInAnyOrder(CONFIG, LISTENER);
        assertThat(topics()).containsExactly("resource.changed");

        reads.clear();
        String next = "c".repeat(40);
        change(next, CONFIG, null);
        index(B, next);
        assertThat(reads).containsOnly(LISTENER);
        assertThat(topics()).doesNotContain("resource.changed", "resource.test");
    }

    @Test
    void renameSwapPublishesBothTargetChunks() {
        snapshot(A, Map.of("a.txt", "first", "b.txt", "second"));
        index(null, A);
        var renames = List.of(new SourceFileChange(SourceChangeType.RENAMED, "a.txt", "b.txt"),
                new SourceFileChange(SourceChangeType.RENAMED, "b.txt", "a.txt"));
        when(source.load(any(SourceChangeEvent.class))).thenAnswer(call -> new SourceChangeSet(
                call.getArgument(0), new SourceCommit(B, null, Instant.now()), renames, true,
                Map.of("b.txt", "first", "a.txt", "second")::get));
        index(A, B);
        assertThat(jdbc.sql("""
                SELECT f.path || '=' || c.content FROM active_code_chunk c
                JOIN indexed_file f ON c.indexed_file_id = f.id WHERE c.service_id = :id
                """).param("id", service).query(String.class).list())
                .containsExactlyInAnyOrder("a.txt=second", "b.txt=first");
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
        change(sha, path, value, Map.of(LISTENER, JAVA));
    }

    private void change(String sha, String path, String value, Map<String, String> dependents) {
        var file = new SourceFileChange(value == null ? SourceChangeType.DELETED : SourceChangeType.MODIFIED, path, path);
        doAnswer(call -> new SourceChangeSet(
                call.getArgument(0), new SourceCommit(sha, null, Instant.now()), List.of(file), true, requested -> {
                    reads.add(requested);
                    if (dependents.containsKey(requested)) return dependents.get(requested);
                    if (requested.equals(path)) return value;
                    throw new AssertionError("unrelated read " + requested);
                })).when(source).load(any(SourceChangeEvent.class));
    }

    private void index(String before, String after) {
        var type = before == null ? IndexingJobType.FULL : IndexingJobType.INCREMENTAL;
        var id = jobs.accept(new IndexingJobRequest(service, SourceProvider.GITHUB, 817L, "main", before,
                after, type, IndexingTrigger.WEBHOOK, null, Instant.now())).job().id();
        assertThat(worker.runOne()).isTrue();
        assertThat(jobs.find(id).orElseThrow().status()).isEqualTo(IndexingJobStatus.COMPLETED);
    }
}
