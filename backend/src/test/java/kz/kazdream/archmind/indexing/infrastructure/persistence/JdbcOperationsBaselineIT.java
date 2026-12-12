package kz.kazdream.archmind.indexing.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.MeterRegistry;
import java.lang.management.ManagementFactory;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;
import kz.kazdream.archmind.indexing.application.IndexingJobLifecycle;
import kz.kazdream.archmind.indexing.application.SingleIndexingWorker;
import kz.kazdream.archmind.indexing.domain.*;
import kz.kazdream.archmind.linking.application.SingleArchitectureReconciliationWorker;
import kz.kazdream.archmind.linking.application.port.out.ProjectionReadinessQueryPort;
import kz.kazdream.archmind.linking.domain.ProjectionAvailability;
import kz.kazdream.archmind.retrieval.application.port.in.FactLookup;
import kz.kazdream.archmind.servicecatalog.application.RegisterServiceCommand;
import kz.kazdream.archmind.servicecatalog.application.ServiceCatalogService;
import kz.kazdream.archmind.servicecatalog.application.port.out.SourceRepositoryValidationPort;
import kz.kazdream.archmind.source.application.SourceChangeDataService;
import kz.kazdream.archmind.source.domain.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** Commits real jobs. Use a separate empty disposable database for each repetition. */
@EnabledIfEnvironmentVariable(named = "ARCHMIND_RUN_BASELINE", matches = "true")
@SpringBootTest(properties = {
    "spring.datasource.url=${FACT_TEST_DB_URL}", "spring.datasource.username=${FACT_TEST_DB_USER}",
    "spring.datasource.password=${FACT_TEST_DB_PASSWORD}", "archmind.indexing.initial-delay=1h",
    "archmind.linking.initial-delay=1h", "archmind.ai.embedding.enabled=false",
    "archmind.discovery.scheduling-enabled=false", "archmind.discovery.reconciliation-enabled=false"
})
class JdbcOperationsBaselineIT {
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
    @Autowired SingleIndexingWorker worker;
    @Autowired SingleArchitectureReconciliationWorker linking;
    @Autowired ProjectionReadinessQueryPort readiness;
    @Autowired FactLookup lookup;
    @Autowired MeterRegistry meters;
    @Autowired JdbcClient jdbc;
    @MockitoBean SourceRepositoryValidationPort validation;
    @MockitoBean SourceChangeDataService source;

    @Test
    void measureSingleWorker() {
        assertThat(jdbc.sql("SELECT count(*) FROM registered_service").query(Long.class).single()).isZero();
        when(validation.validate(any())).thenReturn(
                SourceRepositoryValidationPort.RepositoryValidationResult.success("GitHub"));
        String a = "a".repeat(40), b = "b".repeat(40);
        when(source.load(any(), eq(a))).thenReturn(SourceRepositorySnapshot.streamed(
                new SourceCommit(a, null, Instant.now()), List.of(PATH), path -> JAVA));
        when(source.load(any(SourceChangeEvent.class))).thenAnswer(call -> new SourceChangeSet(
                call.getArgument(0), new SourceCommit(b, null, Instant.now()),
                List.of(new SourceFileChange(SourceChangeType.MODIFIED, PATH, PATH)), true,
                path -> JAVA.replace("v1", "v2")));
        Map<UUID, Long> projects = new LinkedHashMap<>();
        for (long n = 1; n <= 100; n++) {
            String name = "consumer-service-" + n;
            projects.put(catalog.register(new RegisterServiceCommand(name, "GITHUB",
                    "https://github.example/team/" + name, n, "main", null, true)).id(), n);
        }
        measure(projects, null, a);
        measure(projects, a, b);
        assertThat(jdbc.sql("SELECT count(*) FROM indexing_job WHERE status='COMPLETED' AND attempt_count=1")
                .query(Integer.class).single()).isEqualTo(200);
        assertThat(readiness.aggregate(projects.keySet())).isEqualTo(ProjectionAvailability.READY);
    }

    private void measure(Map<UUID, Long> projects, String before, String after) {
        var type = before == null ? IndexingJobType.FULL : IndexingJobType.INCREMENTAL;
        Map<UUID, Long> starts = new LinkedHashMap<>();
        for (var entry : projects.entrySet()) {
            starts.put(entry.getKey(), System.nanoTime());
            jobs.accept(new IndexingJobRequest(entry.getKey(), SourceProvider.GITHUB, entry.getValue(),
                    "main", before, after, type, IndexingTrigger.WEBHOOK, null, Instant.now()));
        }
        List<Long> ready = new ArrayList<>(), search = new ArrayList<>();
        long heap = 0;
        for (int i = 0; i < projects.size(); i++) {
            assertThat(worker.runOne()).isTrue();
            // Related publications can supersede queued projections. Drain all resulting work.
            int reconciliations = 0;
            while (linking.runOne()) {
                assertThat(++reconciliations).as("projection queue must converge").isLessThan(1000);
            }
            var statuses = readiness.statuses(starts.keySet());
            long now = System.nanoTime();
            starts.entrySet().removeIf(entry -> {
                var status = statuses.get(entry.getKey());
                if (status == null || status.availability() != ProjectionAvailability.READY
                        || !after.equals(status.indexedCommitSha())) return false;
                ready.add(now - entry.getValue());
                return true;
            });
            long start = System.nanoTime();
            var facts = lookup.search("resource.changed", 0);
            search.add(System.nanoTime() - start);
            assertThat(facts.items()).isNotEmpty();
            heap = Math.max(heap, ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed());
        }
        assertThat(ready).hasSize(projects.size());
        var acquire = meters.get("hikaricp.connections.acquire").timer();
        System.out.printf(Locale.ROOT,
                "BASELINE %s readyP95Ms=%.2f searchP95Ms=%.2f heapMiB=%d poolAcquireMeanMs=%.4f poolAcquireMaxMs=%.4f%n",
                type, p95(ready), p95(search), heap >> 20, acquire.mean(TimeUnit.MILLISECONDS),
                acquire.max(TimeUnit.MILLISECONDS));
    }

    private static double p95(List<Long> samples) {
        samples.sort(Long::compare);
        return samples.get((int) Math.ceil(samples.size() * 0.95) - 1) / 1e6;
    }
}
