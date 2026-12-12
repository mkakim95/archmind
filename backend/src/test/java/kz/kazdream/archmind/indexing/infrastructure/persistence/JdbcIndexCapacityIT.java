package kz.kazdream.archmind.indexing.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.MeterRegistry;
import java.lang.management.ManagementFactory;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import kz.kazdream.archmind.indexing.application.IndexDispatcher;
import kz.kazdream.archmind.indexing.application.IndexingJobLifecycle;
import kz.kazdream.archmind.indexing.domain.*;
import kz.kazdream.archmind.linking.application.SingleArchitectureReconciliationWorker;
import kz.kazdream.archmind.linking.application.port.out.ProjectionReadinessQueryPort;
import kz.kazdream.archmind.linking.domain.ProjectionAvailability;
import kz.kazdream.archmind.retrieval.application.port.in.FactLookup;
import kz.kazdream.archmind.servicecatalog.application.RegisterServiceCommand;
import kz.kazdream.archmind.servicecatalog.application.ServiceCatalogService;
import kz.kazdream.archmind.servicecatalog.application.port.out.SourceRepositoryValidationPort;
import kz.kazdream.archmind.source.application.SourceChangeDataService;
import kz.kazdream.archmind.source.application.port.out.SourceClientException;
import kz.kazdream.archmind.source.application.port.out.SourceFailureType;
import kz.kazdream.archmind.source.domain.*;
import kz.kazdream.archmind.source.infrastructure.ProviderRequestBudget;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** Commits real jobs. Use a separate empty disposable database for each repetition. */
@EnabledIfEnvironmentVariable(named = "FACT_TEST_DB_URL", matches = ".+")
@EnabledIfSystemProperty(named = "pilot.workers", matches = "1|2|4")
@SpringBootTest(properties = {
    "archmind.indexing.workers=${pilot.workers}", "archmind.indexing.retry-delay=100ms",
    "archmind.provider-budget.requests-per-second=200", "archmind.provider-budget.concurrency=4",
    "spring.datasource.url=${FACT_TEST_DB_URL}", "spring.datasource.username=${FACT_TEST_DB_USER}",
    "spring.datasource.password=${FACT_TEST_DB_PASSWORD}", "archmind.indexing.initial-delay=1h",
    "archmind.linking.initial-delay=1h", "archmind.ai.embedding.enabled=false",
    "archmind.discovery.scheduling-enabled=false", "archmind.discovery.reconciliation-enabled=false"
})
class JdbcIndexCapacityIT {
    static final String PATH = "src/main/java/Consumer.java";
    static final String JAVA = """
            import org.springframework.kafka.annotation.KafkaListener;
            class Consumer {
                @KafkaListener(topics = "resource.changed.v1")
                void receive(String payload) {}
            }
            """;
    @Autowired ServiceCatalogService catalog;
    @Autowired IndexingJobLifecycle jobs;
    @Autowired IndexDispatcher dispatcher;
    @Autowired SingleArchitectureReconciliationWorker linking;
    @Autowired ProjectionReadinessQueryPort readiness;
    @Autowired FactLookup lookup;
    @Autowired MeterRegistry meters;
    @Autowired JdbcClient jdbc;
    @MockitoBean SourceRepositoryValidationPort validation;
    @MockitoBean SourceChangeDataService source;

    @Autowired ProviderRequestBudget budget;

    static final String A = "a".repeat(40), B = "b".repeat(40);
    static final Path REFERENCE = Path.of("target/capacity-reference.txt");
    final int workers = Integer.getInteger("pilot.workers");
    final AtomicBoolean expire = new AtomicBoolean(true), throttle = new AtomicBoolean(true);
    final AtomicInteger active = new AtomicInteger(), peak = new AtomicInteger(), deferred = new AtomicInteger();
    final Map<SourceProvider, Concurrency> origins = Map.of(
            SourceProvider.GITEA, new Concurrency(), SourceProvider.GITLAB, new Concurrency());
    final List<String> measurements = new ArrayList<>();

    static class Concurrency {
        final AtomicInteger running = new AtomicInteger();
        final AtomicInteger peak = new AtomicInteger();
    }

    final Map<Long, UUID> services = new LinkedHashMap<>();

    @Test
    void comparePublications() throws Exception {
        if (workers > 1) assertThat(REFERENCE).as("run one worker first").exists();
        assertThat(count("SELECT count(*) FROM registered_service")).isZero();
        when(validation.validate(any())).thenReturn(
                SourceRepositoryValidationPort.RepositoryValidationResult.success("synthetic"));
        when(source.load(any(), eq(A))).thenAnswer(call -> snapshot(call.getArgument(0)));
        when(source.load(any(SourceChangeEvent.class))).thenAnswer(call -> changes(call.getArgument(0)));
        for (long id = 1; id <= 100; id++) {
            String name = "consumer-service-" + id;
            SourceProvider provider = provider(id);
            services.put(id, catalog.register(new RegisterServiceCommand(name, provider.name(),
                    "https://" + provider.identifier() + ".example/team/" + name, id, "main", null, true)).id());
        }
        measure(IndexingJobType.FULL);
        measure(IndexingJobType.INCREMENTAL);
        dispatcher.close();
        Files.write(Files.createTempFile(Path.of("target"), "capacity-" + workers + "-", ".log"), measurements);
        assertThat(throttle.get()).isFalse();
        assertThat(expire.get()).isFalse();
        assertThat(meters.find("archmind.projection.attempt").tag("result", "lease_lost").timer()).isNull();
        assertThat(meters.get("archmind.index.attempt").tag("result", "lease_lost").timer().count()).isOne();
        assertThat(meters.get("hikaricp.connections.timeout").counter().count()).isZero();
        assertThat(count("SELECT count(*) FROM index_stage")).isZero();
        assertThat(count("SELECT count(*) FROM indexing_job WHERE status='COMPLETED'")).isEqualTo(200);
        assertThat(count("SELECT sum(attempt_count) FROM indexing_job")).isEqualTo(202);
        assertThat(count("SELECT count(*) FROM evidence WHERE retired_at IS NOT NULL")).isPositive();
        assertThat(count("SELECT count(*) FROM active_evidence WHERE commit_sha=repeat('b',40)")).isPositive();
        var result = normalized();
        Path output = Files.createTempFile(Path.of("target"), "capacity-" + workers + "-", ".txt");
        Files.write(output, result);
        if (workers == 1 && Files.notExists(REFERENCE)) Files.write(REFERENCE, result);
        assertThat(output).hasSameTextualContentAs(REFERENCE);
    }

    private static SourceProvider provider(long id) {
        return id % 2 == 0 ? SourceProvider.GITLAB : SourceProvider.GITEA;
    }

    private SourceRepositorySnapshot snapshot(RepositoryCoordinates repo) {
        long id = repo.projectId();
        if (id == 2 && expire.getAndSet(false)) {
            assertThat(jdbc.sql("""
                    UPDATE indexing_job SET heartbeat_at=clock_timestamp()-interval '1 hour'
                    WHERE status='RUNNING' AND provider_project_id=2
                    """).update()).isOne();
        }
        return request(repo, () -> {
            if (id == 3 && throttle.getAndSet(false)) {
                throw new SourceClientException(SourceFailureType.RATE_LIMITED,
                        "fixture", Duration.ofMillis(100), null);
            }
            var paths = new ArrayList<>(List.of(path(id)));
            if (id == 1) IntStream.range(1, 256).forEach(i -> paths.add("src/main/java/Item" + i + ".java"));
            return SourceRepositorySnapshot.streamed(new SourceCommit(A, null, Instant.EPOCH), paths,
                    path -> request(repo, () -> content(id, path, "v1")));
        });
    }

    private SourceChangeSet changes(SourceChangeEvent event) {
        var repo = event.repository();
        String path = path(repo.projectId());
        return request(repo, () -> new SourceChangeSet(event, new SourceCommit(B, null, Instant.EPOCH),
                List.of(new SourceFileChange(SourceChangeType.MODIFIED, path, path)), true,
                file -> request(repo, () -> content(repo.projectId(), file, "v2"))));
    }

    private static String path(long id) {
        return id == 99 ? "file.unknown" : id == 100 ? "openapi.yaml" : PATH;
    }

    private static String content(long id, String path, String version) {
        if (id == 99) return version;
        if (id == 100) return """
                openapi: 3.0.3
                info: {title: Resources, version: 1.0.0}
                paths:
                  /resources/%s:
                    get:
                      responses:
                        '200': {description: OK}
                """.formatted(version);
        if (!path.equals(PATH)) return "class " + path.substring(path.lastIndexOf('/') + 1, path.indexOf('.')) + " {}";
        return JAVA.replace("v1", id + "." + version);
    }

    private <T> T request(RepositoryCoordinates repo, Supplier<T> reply) {
        try {
            return budget.execute(URI.create(repo.repositoryUrl()), () -> {
                var origin = origins.get(repo.provider());
                origin.peak.accumulateAndGet(origin.running.incrementAndGet(), Math::max);
                peak.accumulateAndGet(active.incrementAndGet(), Math::max);
                try {
                    Thread.sleep(5);
                    return reply.get();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(interrupted);
                } finally {
                    active.decrementAndGet();
                    origin.running.decrementAndGet();
                }
            });
        } catch (SourceClientException failure) {
            if (failure.failureType() == SourceFailureType.ADMISSION_DELAY) deferred.incrementAndGet();
            throw failure;
        }
    }

    private void measure(IndexingJobType type) throws InterruptedException {
        boolean full = type == IndexingJobType.FULL;
        String sha = full ? A : B;
        long start = System.nanoTime(), gc = gcMillis();
        peak.set(0);
        services.forEach((id, service) -> jobs.accept(new IndexingJobRequest(service, provider(id), id,
                "main", full ? null : A, sha, type, full ? IndexingTrigger.MANUAL : IndexingTrigger.WEBHOOK,
                null, Instant.now())));
        List<Double> search = new ArrayList<>();
        long heap = 0, stage = 0, backlog = 0;
        // Poll independently of search time. Drain projections after the burst to include
        // the full backlog without racing obsolete generations against new publications.
        long expired = 0;
        try (var poller = Executors.newSingleThreadScheduledExecutor()) {
            var tick = poller.scheduleWithFixedDelay(dispatcher::poll, 0, 10, TimeUnit.MILLISECONDS);
            while (true) {
                boolean published = count("SELECT count(*) FROM indexing_job WHERE status='COMPLETED'")
                        == (full ? 100 : 200);
                if (published) tick.cancel(false);
                expired = Math.max(expired, count("""
                        SELECT count(*) FROM indexing_job WHERE status='RUNNING'
                          AND NOT (provider_project_id=2 AND job_type='FULL' AND attempt_count=1)
                          AND heartbeat_at + lease_duration < clock_timestamp()
                        """));
                backlog = Math.max(backlog, count("""
                        SELECT count(*) FROM architecture_reconciliation_job WHERE status IN ('PENDING','RETRY','RUNNING')
                        """));
                if (published) {
                    for (int i = 0; i < 5; i++) {
                        if (!linking.runOne()) break;
                    }
                }
                long query = System.nanoTime();
                lookup.search("resource.changed", 0);
                search.add((System.nanoTime() - query) / 1e6);
                heap = Math.max(heap, ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed());
                stage = Math.max(stage, count("SELECT pg_total_relation_size('index_stage')"));
                assertThat(count("SELECT count(*) FROM indexing_job WHERE status='FAILED'")).isZero();
                if (published) {
                    assertThat(count("SELECT count(*) FROM architecture_projection_frontier WHERE status='REINDEX_REQUIRED'")).isZero();
                    if (count("""
                            SELECT count(*) FROM architecture_reconciliation_job
                            WHERE status IN ('PENDING','RUNNING','RETRY')
                            """) == 0) break;
                }
                assertThat(System.nanoTime() - start).isLessThan(Duration.ofMinutes(10).toNanos());
                Thread.sleep(2);
            }
        }
        assertThat(readiness.aggregate(Set.copyOf(services.values()))).isEqualTo(ProjectionAvailability.READY);
        assertThat(lookup.search("resource.changed", 0).items()).isNotEmpty();
        var rows = jdbc.sql("""
                SELECT extract(epoch from j.started_at-j.created_at)*1000 AS wait,
                       extract(epoch from j.finished_at-j.created_at)*1000 AS publish,
                       extract(epoch from f.completed_at-j.created_at)*1000 AS ready
                FROM indexing_job j JOIN indexed_commit c ON c.id=j.indexed_commit_id
                JOIN architecture_projection_frontier f ON f.indexed_commit_id=c.id
                WHERE c.commit_sha=:sha
                """).param("sha", sha).query((rs, i) -> new double[]{
                        rs.getDouble(1), rs.getDouble(2), rs.getDouble(3)}).list();
        assertThat(rows).hasSize(100);
        var acquire = meters.get("hikaricp.connections.acquire").timer();
        long losses = meters.get("archmind.index.attempt").tag("result", "lease_lost").timer().count();
        String report = String.format(Locale.ROOT,
                "CAPACITY workers=%d %s waitMs=%s publishMs=%s readyMs=%s searchMs=%s totalMs=%d peakRequests=%d "
                + "throttle=%d deferred=%d gcMs=%d heapMiB=%d stageKiB=%d acquireMaxMs=%.3f backlog=%d "
                + "giteaPeak=%d gitlabPeak=%d unexpectedExpired=%d cumulativeLeaseLosses=%d poolTimeouts=%.0f",
                workers, type, percentiles(rows.stream().map(r -> r[0]).toList()),
                percentiles(rows.stream().map(r -> r[1]).toList()), percentiles(rows.stream().map(r -> r[2]).toList()),
                percentiles(search), (System.nanoTime() - start) / 1_000_000, peak.get(), full && !throttle.get() ? 1 : 0,
                deferred.getAndSet(0), gcMillis() - gc, heap >> 20, stage >> 10, acquire.max(TimeUnit.MILLISECONDS), backlog,
                origins.get(SourceProvider.GITEA).peak.get(), origins.get(SourceProvider.GITLAB).peak.get(),
                expired, losses, meters.get("hikaricp.connections.timeout").counter().count());
        System.out.println(report);
        measurements.add(report);
        assertThat(expired).isZero();
        origins.values().forEach(origin -> assertThat(origin.peak.getAndSet(0)).isBetween(1, 4));
    }

    private long count(String sql) {
        return jdbc.sql(sql).query(Long.class).single();
    }

    private static long gcMillis() {
        return ManagementFactory.getGarbageCollectorMXBeans().stream().mapToLong(bean -> bean.getCollectionTime()).sum();
    }

    private static String percentiles(List<Double> samples) {
        var sorted = samples.stream().sorted().toList();
        return String.format(Locale.ROOT, "%.2f/%.2f", sorted.get((samples.size()-1)/2),
                sorted.get((int) Math.ceil(samples.size()*0.95)-1));
    }

    private List<String> normalized() {
        return jdbc.sql("""
                WITH facts AS (
                    SELECT ne.evidence_id, 'node' kind, n.node_type type, n.stable_key key, ne.observed_attributes attrs
                    FROM architecture_node_evidence ne JOIN architecture_node n ON n.id=ne.node_id
                    UNION ALL
                    SELECT re.evidence_id, 'edge', r.relation_type, r.stable_key, r.attributes
                    FROM architecture_relation_evidence re JOIN architecture_relation r ON r.id=re.relation_id
                )
                SELECT jsonb_build_array(s.stable_key, e.file_path, e.commit_sha, e.start_line, e.end_line,
                     e.analyzer_name, e.analyzer_version, e.confidence, e.retired_at IS NOT NULL,
                     f.kind, f.type, f.key, replace(f.attrs::text,s.id::text,s.stable_key))::text
                FROM evidence e JOIN registered_service s ON s.id=e.service_id LEFT JOIN facts f ON f.evidence_id=e.id
                UNION ALL
                SELECT jsonb_build_array(s.stable_key, i.interaction_type, i.status, r.resource_kind,
                     replace(r.namespace_key,s.id::text,s.stable_key), r.canonical_key, i.confidence,
                     support.support_role, e.file_path, e.commit_sha, e.start_line, e.end_line)::text
                FROM active_service_resource_interaction i JOIN registered_service s ON s.id=i.service_id
                JOIN canonical_architecture_resource r ON r.id=i.resource_id
                LEFT JOIN service_resource_interaction_evidence support ON support.interaction_id=i.id
                LEFT JOIN active_evidence e ON e.id=support.evidence_id
                UNION ALL
                SELECT jsonb_build_array(j.provider, j.provider_project_id, j.branch_name, j.job_type, j.status,
                     c.commit_sha, j.total_files, j.processed_files, j.skipped_files, j.attempt_count,
                     row_number() over(partition by c.branch_id order by j.finished_at))::text
                FROM indexing_job j JOIN indexed_commit c ON j.indexed_commit_id=c.id
                ORDER BY 1
                """).query(String.class).list();
    }
}
