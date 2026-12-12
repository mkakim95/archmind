package kz.kazdream.archmind.operations.infrastructure.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.indexing.infrastructure.persistence.IndexingEligibility;
import kz.kazdream.archmind.linking.application.port.out.ProjectionReadinessQueryPort;
import kz.kazdream.archmind.linking.application.port.out.ProjectionReadinessQueryPort.ProjectionStatus;
import kz.kazdream.archmind.linking.domain.ProjectionAvailability;
import kz.kazdream.archmind.llm.EmbeddingProperties;
import kz.kazdream.archmind.llm.application.port.out.EmbeddingCoverageStore.Coverage;
import kz.kazdream.archmind.operations.application.OperationsQuery;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class JdbcOperationsQuery implements OperationsQuery {
    private final JdbcClient jdbc;
    private final ProjectionReadinessQueryPort projections;
    private final EmbeddingProperties embeddings;

    public JdbcOperationsQuery(JdbcClient jdbc, ProjectionReadinessQueryPort projections, EmbeddingProperties embeddings) {
        this.jdbc = jdbc;
        this.projections = projections;
        this.embeddings = embeddings;
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page read(int offset, int limit, Instant now) {
        if (offset < 0 || limit < 1 || limit > 100) {
            throw new IllegalArgumentException("Expected nonnegative offset and limit between 1 and 100");
        }
        var ids = jdbc.sql("""
                SELECT s.id FROM registered_service s JOIN service_catalog_entry c ON c.service_id = s.id
                WHERE s.status = 'ACTIVE'
                ORDER BY s.display_name, s.id OFFSET :offset LIMIT :size
                """).param("offset", offset).param("size", limit + 1).query(UUID.class).list();
        if (ids.isEmpty()) return new Page(List.of(), false, now);

        var selected = Set.copyOf(ids.subList(0, Math.min(limit, ids.size())));
        var statuses = projections.statuses(selected);
        var unknown = new ProjectionStatus(ProjectionAvailability.NOT_BUILT, null);
        var items = jdbc.sql(DETAILS)
                .param("ids", selected)
                .param("now", now.atOffset(ZoneOffset.UTC))
                .param("model", EmbeddingProperties.APPROVED_MODEL)
                .query((rs, row) -> {
                    var id = rs.getObject("service_id", UUID.class);
                    return item(rs, id, statuses.getOrDefault(id, unknown).availability());
                }).list();
        return new Page(items, ids.size() > limit, now);
    }

    private Item item(ResultSet rs, UUID id, ProjectionAvailability projection) throws SQLException {
        var coverage = new Coverage(embeddings.enabled(), rs.getLong("eligible"), rs.getLong("ready"),
                rs.getLong("pending"), rs.getLong("failed"));
        var published = rs.getString("published_sha");
        var latest = rs.getString("attempt_status");
        var head = HeadStatus.valueOf(rs.getString("head_status"));
        var reasons = new ArrayList<String>();
        if (published == null) reasons.add("NEVER_INDEXED");
        if ("FAILED".equals(latest)) reasons.add("ATTEMPT_FAILED");
        if (rs.getBoolean("blocked")) reasons.add("BLOCKED_PREDECESSOR");
        if (rs.getBoolean("expired")) reasons.add("LEASE_EXPIRED");
        if (projection != ProjectionAvailability.READY) reasons.add("PROJECTION_INCOMPLETE");
        if (!coverage.enabled()) {
            reasons.add("EMBEDDINGS_DISABLED");
        } else {
            if (coverage.failed() > 0) reasons.add("VECTOR_FAILED");
            // Missing embeddings count towards the backlog even before they have a queue row.
            if (coverage.eligible() > coverage.ready() + coverage.failed()) reasons.add("VECTOR_PENDING");
        }
        switch (head) {
            case UNKNOWN -> reasons.add("HEAD_UNKNOWN");
            case DRIFTED -> reasons.add("HEAD_DRIFTED");
            case CATCHING_UP -> reasons.add("CATCHING_UP");
            case CURRENT -> { }
        }
        return new Item(id, rs.getString("display_name"), published,
                rs.getObject("publication_generation", Long.class), latest, rs.getString("attempt_commit"),
                time(rs, "waiting_at"), time(rs, "retry_at"), time(rs, "heartbeat_at"),
                projection, coverage, head, List.copyOf(reasons));
    }

    private static Instant time(ResultSet rs, String column) throws SQLException {
        var value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    // As in observeBranch, only a chain from the branch frontier can establish a pending tip.
    // Aggregate jobs and published chunks separately so each can have many rows per service.
    private static final String DETAILS = """
            WITH RECURSIVE latest AS (
                SELECT DISTINCT ON (c.service_id) c.service_id, j.status, i.commit_sha
                FROM service_catalog_entry c
                JOIN indexed_commit i ON i.branch_id = c.indexed_branch_id
                JOIN indexing_job j ON j.indexed_commit_id = i.id
                WHERE c.service_id IN (:ids) AND j.status <> 'SUPERSEDED'
                ORDER BY c.service_id, j.created_at DESC, j.id DESC
            ), active_jobs AS (
                SELECT c.service_id, repo_branch.head_commit_sha, indexed.commit_sha, job.id, job.status,
                       job.created_at, job.available_at, job.heartbeat_at, job.lease_duration,
                       job.before_commit_sha, job.cancel_requested_at,
            """ + IndexingEligibility.PREDECESSOR_MATCH + """
                       IS NOT TRUE AS blocked
                FROM service_catalog_entry c
                JOIN repository_branch repo_branch ON repo_branch.id = c.indexed_branch_id
                JOIN indexed_commit indexed ON indexed.branch_id = repo_branch.id
                JOIN indexing_job job ON job.indexed_commit_id = indexed.id
                WHERE c.service_id IN (:ids) AND job.status IN ('ACCEPTED', 'RETRYABLE', 'RUNNING')
            ), work AS (
                SELECT * FROM active_jobs WHERE cancel_requested_at IS NULL
            ), reachable(service_id, sha) AS (
                SELECT service_id, commit_sha FROM work WHERE before_commit_sha IS NOT DISTINCT FROM head_commit_sha
                UNION
                SELECT w.service_id, w.commit_sha FROM work w JOIN reachable r
                  ON r.service_id = w.service_id AND r.sha = w.before_commit_sha
            ), tip AS (
                SELECT DISTINCT ON (w.service_id) w.service_id, w.commit_sha, w.created_at
                FROM work w JOIN reachable r ON r.service_id = w.service_id AND r.sha = w.commit_sha
                ORDER BY w.service_id, w.created_at DESC, w.id DESC
            ), jobs AS (
                SELECT service_id,
                       min(created_at) FILTER (WHERE status IN ('ACCEPTED','RETRYABLE')) AS waiting_at,
                       min(available_at) FILTER (WHERE status = 'RETRYABLE') AS retry_at,
                       max(heartbeat_at) FILTER (WHERE status = 'RUNNING') AS heartbeat_at,
                       bool_or(status = 'RUNNING' AND heartbeat_at + lease_duration < :now) AS expired,
                       bool_or(blocked) FILTER (WHERE status IN ('ACCEPTED','RETRYABLE')) AS blocked
                FROM active_jobs GROUP BY service_id
            ), vectors AS (
                SELECT chunk.service_id, count(*) AS eligible,
                       count(*) FILTER (WHERE e.status = 'READY') AS ready,
                       count(*) FILTER (WHERE e.status = 'PENDING') AS pending,
                       count(*) FILTER (WHERE e.status = 'FAILED') AS failed
                FROM active_code_chunk chunk
                LEFT JOIN chunk_embedding e ON e.chunk_id = chunk.id AND e.model_identifier = :model
                  AND e.source_content_hash = chunk.content_hash
                WHERE chunk.service_id IN (:ids)
                GROUP BY chunk.service_id
            )
            SELECT c.service_id, s.display_name, published.commit_sha AS published_sha, p.publication_generation,
                   latest.status AS attempt_status, latest.commit_sha AS attempt_commit,
                   jobs.waiting_at, jobs.retry_at, jobs.heartbeat_at, jobs.expired, jobs.blocked,
                   vectors.eligible, vectors.ready, vectors.pending, vectors.failed,
                   CASE WHEN h.checked_at IS NULL OR h.error_code IS NOT NULL OR h.observed_at IS NULL OR h.observed_at > :now
                          OR h.observed_sha IS NULL OR h.due_at <= :now
                          OR h.observed_repository_id IS DISTINCT FROM c.repository_id
                          OR h.observed_branch_id IS DISTINCT FROM c.indexed_branch_id THEN 'UNKNOWN'
                        WHEN h.observed_sha <> tip.commit_sha AND h.observed_at < tip.created_at THEN 'UNKNOWN'
                        WHEN h.observed_sha = published.commit_sha THEN 'CURRENT'
                        WHEN h.observed_sha = tip.commit_sha THEN 'CATCHING_UP'
                        WHEN h.observed_at < published.completed_at THEN 'UNKNOWN'
                        ELSE 'DRIFTED' END AS head_status
            FROM service_catalog_entry c
            JOIN registered_service s ON s.id = c.service_id
            LEFT JOIN published_service_revision p ON p.service_id = c.service_id
            LEFT JOIN indexed_commit published ON published.id = p.indexed_commit_id
            LEFT JOIN branch_head_check h ON h.service_id = c.service_id
            LEFT JOIN latest ON latest.service_id = c.service_id
            LEFT JOIN jobs ON jobs.service_id = c.service_id
            LEFT JOIN tip ON tip.service_id = c.service_id
            LEFT JOIN vectors ON vectors.service_id = c.service_id
            WHERE c.service_id IN (:ids) ORDER BY s.display_name, s.id
            """;
}
