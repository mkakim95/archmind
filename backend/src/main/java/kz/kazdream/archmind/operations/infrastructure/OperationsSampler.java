package kz.kazdream.archmind.operations.infrastructure;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.function.ToDoubleFunction;
import kz.kazdream.archmind.indexing.domain.IndexingJob;
import kz.kazdream.archmind.indexing.infrastructure.persistence.IndexingEligibility;
import kz.kazdream.archmind.llm.EmbeddingProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/** One statement gives all gauges the same PostgreSQL snapshot. Scrapes only read memory. */
@Configuration(proxyBeanMethods = false)
public class OperationsSampler {
    private static final Logger LOGGER = LoggerFactory.getLogger(OperationsSampler.class);
    private final JdbcClient jdbc;
    private volatile Snapshot last;

    public OperationsSampler(MeterRegistry registry, JdbcClient jdbc,
            @Value("${archmind.ai.embedding.enabled:false}") boolean embeddingsEnabled) {
        this.jdbc = jdbc;
        gauge(registry, "index.queue.depth", Snapshot::depth);
        gauge(registry, "index.queue.oldest.seconds", Snapshot::oldest);
        gauge(registry, "index.leases.expired", Snapshot::expired);
        gauge(registry, "projection.failed", Snapshot::failed);
        gauge(registry, "vector.backlog", Snapshot::backlog);
        gauge(registry, "head.unavailable", Snapshot::unavailable);
        gauge(registry, "operations.sample.timestamp.seconds", s -> s.at().toEpochMilli() / 1000.0);
        registry.gauge("archmind.vector.enabled", this, ignored -> embeddingsEnabled ? 1 : 0);
        registry.gauge("archmind.operations.sample.age.seconds", this, sampler -> {
            var sample = sampler.last;
            return sample == null ? Double.POSITIVE_INFINITY
                    : Math.max(0, System.currentTimeMillis() - sample.at().toEpochMilli()) / 1000.0;
        });
    }

    private void gauge(MeterRegistry registry, String suffix, ToDoubleFunction<Snapshot> value) {
        registry.gauge("archmind." + suffix, this, sampler -> {
            var sample = sampler.last;
            return sample == null ? Double.NaN : value.applyAsDouble(sample);
        });
    }

    // Keep samples independent of the two scheduler threads used by indexing and embeddings.
    @Bean(defaultCandidate = false)
    ThreadPoolTaskScheduler operationsTaskScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setThreadNamePrefix("archmind-operations-");
        return scheduler;
    }

    @Scheduled(scheduler = "operationsTaskScheduler", fixedDelayString = "${archmind.operations.sample-interval:30s}")
    public void sample() {
        Instant now = Instant.now();
        try {
            last = jdbc.sql(SAMPLE)
                    .param("now", now.atOffset(ZoneOffset.UTC))
                    .param("legacy", IndexingJob.LEGACY_REINDEX_REQUIRED)
                    .param("model", EmbeddingProperties.APPROVED_MODEL)
                    .query((rs, row) -> new Snapshot(now, rs.getLong("depth"), rs.getDouble("oldest"),
                            rs.getLong("expired"), rs.getLong("failed"), rs.getLong("backlog"),
                            rs.getLong("unavailable")))
                    .single();
        } catch (RuntimeException failure) {
            LOGGER.warn("Operations sample failed ({}), retaining previous sample", failure.getClass().getSimpleName());
        }
    }

    private record Snapshot(Instant at, long depth, double oldest, long expired, long failed,
                            long backlog, long unavailable) {}

    private static final String SAMPLE = IndexingEligibility.UNRECOVERED + """
            , waiting AS (
                SELECT job.available_at
            """ + IndexingEligibility.FROM_AND_WHERE + """
                  AND job.status IN ('ACCEPTED', 'RETRYABLE') AND job.available_at <= :now
            )
            SELECT count(*) AS depth,
                   coalesce(extract(epoch FROM (:now - min(available_at))), 0) AS oldest,
                   (SELECT count(*) FROM indexing_job j
                    JOIN indexed_commit i ON i.id = j.indexed_commit_id
                    JOIN service_catalog_entry c ON c.service_id = i.service_id AND c.indexed_branch_id = i.branch_id
                    JOIN registered_service s ON s.id = c.service_id AND s.status = 'ACTIVE'
                    WHERE j.status = 'RUNNING' AND j.heartbeat_at + j.lease_duration < :now) AS expired,
                   (SELECT count(*) FROM architecture_projection_frontier f
                    JOIN published_service_revision p USING (service_id, indexed_commit_id, publication_generation)
                    WHERE f.status = 'FAILED') AS failed,
                   (SELECT count(*) FROM active_code_chunk chunk
                    WHERE NOT EXISTS (SELECT 1 FROM chunk_embedding e WHERE e.chunk_id = chunk.id
                        AND e.model_identifier = :model AND e.source_content_hash = chunk.content_hash
                        AND e.status = 'READY')) AS backlog,
                   (SELECT count(*) FROM service_catalog_entry c
                    JOIN registered_service s ON s.id = c.service_id AND s.status = 'ACTIVE'
                    LEFT JOIN branch_head_check h ON h.service_id = c.service_id
                    LEFT JOIN published_service_revision p ON p.service_id = c.service_id
                    LEFT JOIN indexed_commit published ON published.id = p.indexed_commit_id
                    WHERE (h.observed_at < published.completed_at AND h.observed_sha <> published.commit_sha)
                       OR h.checked_at IS NULL OR h.error_code IS NOT NULL OR h.observed_at IS NULL
                       OR h.observed_at > :now OR h.observed_sha IS NULL OR h.due_at <= :now
                       OR h.observed_repository_id IS DISTINCT FROM c.repository_id
                       OR h.observed_branch_id IS DISTINCT FROM c.indexed_branch_id) AS unavailable
            FROM waiting
            """;
}
