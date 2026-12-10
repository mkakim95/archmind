package kz.kazdream.archmind.llm.infrastructure;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import kz.kazdream.archmind.infrastructure.persistence.PgVectorCodec;
import kz.kazdream.archmind.llm.EmbeddingProperties;
import kz.kazdream.archmind.llm.application.port.out.EmbeddingWorkStore;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class JdbcEmbeddingWorkStore implements EmbeddingWorkStore {

    private final JdbcClient jdbc;

    public JdbcEmbeddingWorkStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional
    public List<EmbeddingWork> claimPending(
            int limit, Instant claimedAt, Instant staleBefore, UUID claimToken) {
        if (limit < 1 || limit > 100) {
            throw new IllegalArgumentException("limit must be between 1 and 100");
        }
        return jdbc.sql("""
                        WITH candidates AS (
                            SELECT embedding.id
                            FROM chunk_embedding embedding
                            JOIN code_chunk chunk ON chunk.id = embedding.chunk_id
                            JOIN indexed_file file ON file.id = chunk.indexed_file_id
                            JOIN indexed_commit indexed ON indexed.id = file.indexed_commit_id
                            JOIN indexing_job job ON job.indexed_commit_id = indexed.id
                            WHERE embedding.status = 'PENDING'
                              AND embedding.available_at <= :claimedAt
                              AND (embedding.claim_at IS NULL OR embedding.claim_at < :staleBefore)
                              AND embedding.model_identifier = :modelIdentifier
                              AND chunk.retired_at IS NULL
                              AND file.retired_at IS NULL
                              AND file.status = 'INDEXED'
                              AND job.status = 'EMBEDDING_PENDING'
                            ORDER BY embedding.available_at, embedding.updated_at, embedding.id
                            FOR UPDATE OF embedding SKIP LOCKED
                            LIMIT :limit
                        ), claimed AS (
                            UPDATE chunk_embedding embedding
                            SET claim_token = :claimToken,
                                claim_at = :claimedAt,
                                attempt_count = embedding.attempt_count + 1,
                                updated_at = :claimedAt
                            FROM candidates
                            WHERE embedding.id = candidates.id
                            RETURNING embedding.id
                        )
                        SELECT embedding.id AS embedding_id,
                               job.id AS job_id,
                               chunk.id AS chunk_id,
                               COALESCE(chunk.content, chunk.searchable_text) AS content,
                               chunk.content_hash,
                               embedding.model_identifier,
                               embedding.model_version,
                               embedding.dimensions,
                               embedding.distance_metric,
                               embedding.attempt_count
                        FROM claimed
                        JOIN chunk_embedding embedding ON embedding.id = claimed.id
                        JOIN code_chunk chunk ON chunk.id = embedding.chunk_id
                        JOIN indexed_file file ON file.id = chunk.indexed_file_id
                        JOIN indexed_commit indexed ON indexed.id = file.indexed_commit_id
                        JOIN indexing_job job ON job.indexed_commit_id = indexed.id
                        ORDER BY embedding.updated_at, embedding.id
                        """)
                .param("claimedAt", databaseTime(claimedAt))
                .param("staleBefore", databaseTime(staleBefore))
                .param("claimToken", claimToken)
                .param("modelIdentifier", EmbeddingProperties.APPROVED_MODEL)
                .param("limit", limit)
                .query((rs, row) -> new EmbeddingWork(
                        rs.getObject("embedding_id", UUID.class),
                        rs.getObject("job_id", UUID.class),
                        rs.getObject("chunk_id", UUID.class),
                        rs.getString("content"),
                        rs.getString("content_hash"),
                        rs.getString("model_identifier"),
                        rs.getString("model_version"),
                        rs.getInt("dimensions"),
                        rs.getString("distance_metric"),
                        rs.getInt("attempt_count")))
                .list();
    }

    @Override
    public boolean markReady(UUID embeddingId, UUID claimToken, float[] vector, Instant readyAt) {
        if (vector == null || vector.length != EmbeddingProperties.APPROVED_DIMENSIONS) {
            throw new IllegalArgumentException("vector must contain exactly 768 values");
        }
        return jdbc.sql("""
                        UPDATE chunk_embedding embedding
                        SET status = 'READY',
                            embedding = CAST(:vector AS vector),
                            ready_at = :readyAt,
                            failed_at = NULL,
                            deleted_at = NULL,
                            last_error = NULL,
                            claim_token = NULL,
                            claim_at = NULL,
                            updated_at = :readyAt
                        FROM code_chunk chunk
                        WHERE embedding.id = :embeddingId
                          AND embedding.chunk_id = chunk.id
                          AND embedding.status = 'PENDING'
                          AND embedding.claim_token = :claimToken
                          AND embedding.source_content_hash = chunk.content_hash
                          AND chunk.retired_at IS NULL
                        """)
                .param("vector", PgVectorCodec.toCosineLiteral(vector))
                .param("readyAt", databaseTime(readyAt))
                .param("embeddingId", embeddingId)
                .param("claimToken", claimToken)
                .update() == 1;
    }

    @Override
    public boolean releaseForRetry(
            UUID embeddingId, UUID claimToken, Instant availableAt, String failureCode) {
        return jdbc.sql("""
                        UPDATE chunk_embedding
                        SET available_at = :availableAt,
                            last_error = :failureCode,
                            claim_token = NULL,
                            claim_at = NULL,
                            updated_at = CURRENT_TIMESTAMP
                        WHERE id = :embeddingId
                          AND status = 'PENDING'
                          AND claim_token = :claimToken
                        """)
                .param("availableAt", databaseTime(availableAt))
                .param("failureCode", failureCode)
                .param("embeddingId", embeddingId)
                .param("claimToken", claimToken)
                .update() == 1;
    }

    @Override
    public boolean markFailed(
            UUID embeddingId, UUID claimToken, String failureCode, Instant failedAt) {
        return jdbc.sql("""
                        UPDATE chunk_embedding
                        SET status = 'FAILED',
                            embedding = NULL,
                            failed_at = :failedAt,
                            ready_at = NULL,
                            deleted_at = NULL,
                            last_error = :failureCode,
                            claim_token = NULL,
                            claim_at = NULL,
                            updated_at = :failedAt
                        WHERE id = :embeddingId
                          AND status = 'PENDING'
                          AND claim_token = :claimToken
                        """)
                .param("failedAt", databaseTime(failedAt))
                .param("failureCode", failureCode)
                .param("embeddingId", embeddingId)
                .param("claimToken", claimToken)
                .update() == 1;
    }

    @Override
    public List<UUID> findCompletableJobs(int limit) {
        return jdbc.sql("""
                        SELECT job.id
                        FROM indexing_job job
                        JOIN indexed_commit indexed ON indexed.id = job.indexed_commit_id
                        WHERE job.status = 'EMBEDDING_PENDING'
                          AND NOT EXISTS (
                              SELECT 1
                              FROM indexed_file file
                              JOIN code_chunk chunk
                                ON chunk.indexed_file_id = file.id
                               AND chunk.retired_at IS NULL
                              LEFT JOIN chunk_embedding embedding
                                ON embedding.chunk_id = chunk.id
                               AND embedding.model_identifier = :modelIdentifier
                              WHERE file.repository_id = indexed.repository_id
                                AND file.retired_at IS NULL
                                AND file.status = 'INDEXED'
                                AND (embedding.id IS NULL OR embedding.status <> 'READY')
                          )
                        ORDER BY job.created_at, job.id
                        LIMIT :limit
                        """)
                .param("modelIdentifier", EmbeddingProperties.APPROVED_MODEL)
                .param("limit", limit)
                .query(UUID.class)
                .list();
    }

    private static java.time.OffsetDateTime databaseTime(Instant value) {
        return value.atOffset(ZoneOffset.UTC);
    }
}
