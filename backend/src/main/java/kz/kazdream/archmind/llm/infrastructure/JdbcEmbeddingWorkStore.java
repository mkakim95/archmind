package kz.kazdream.archmind.llm.infrastructure;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import kz.kazdream.archmind.infrastructure.persistence.PgVectorCodec;
import kz.kazdream.archmind.llm.EmbeddingProperties;
import kz.kazdream.archmind.llm.application.port.out.EmbeddingCoverageStore;
import kz.kazdream.archmind.llm.application.port.out.EmbeddingWorkStore;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class JdbcEmbeddingWorkStore implements EmbeddingWorkStore, EmbeddingCoverageStore {

    private static final String ELIGIBLE_CHUNKS = """
            WITH eligible AS (
                SELECT chunk.id, chunk.content_hash
                FROM active_code_chunk chunk
                JOIN indexed_file file ON file.id = chunk.indexed_file_id
                JOIN service_catalog_entry c ON c.service_id = chunk.service_id AND c.repository_id = file.repository_id
                JOIN registered_service s ON s.id = c.service_id
                WHERE chunk.service_id = :serviceId
                  AND s.status = 'ACTIVE' AND c.last_indexing_status = 'SUCCEEDED'
            )
            """;

    private static final String LIVE_CLAIM = """
            FROM active_code_chunk chunk
            WHERE embedding.id = :embeddingId
              AND embedding.chunk_id = chunk.id
              AND embedding.status = 'PENDING'
              AND embedding.claim_token = :claimToken
              AND embedding.source_content_hash = chunk.content_hash
            """;

    private final JdbcClient jdbc;
    private final EmbeddingProperties properties;

    public JdbcEmbeddingWorkStore(JdbcClient jdbc, EmbeddingProperties properties) {
        this.jdbc = jdbc;
        this.properties = properties;
    }

    @Override
    public Coverage coverage(UUID serviceId) {
        return jdbc.sql(ELIGIBLE_CHUNKS + """
                        SELECT count(*) AS eligible,
                               count(*) FILTER (WHERE embedding.status = 'READY') AS ready,
                               count(*) FILTER (WHERE embedding.status = 'PENDING') AS pending,
                               count(*) FILTER (WHERE embedding.status = 'FAILED') AS failed
                        FROM eligible
                        LEFT JOIN chunk_embedding embedding ON embedding.chunk_id = eligible.id
                          AND embedding.model_identifier = :modelIdentifier
                          AND embedding.source_content_hash = eligible.content_hash
                        """)
                .param("serviceId", serviceId)
                .param("modelIdentifier", EmbeddingProperties.APPROVED_MODEL)
                .query((rs, row) -> new Coverage(properties.enabled(), rs.getLong("eligible"),
                        rs.getLong("ready"), rs.getLong("pending"), rs.getLong("failed")))
                .single();
    }

    @Override
    public int requeueFailed(UUID serviceId) {
        return jdbc.sql(ELIGIBLE_CHUNKS + """
                        UPDATE chunk_embedding embedding
                        SET status = 'PENDING', attempt_count = 0,
                            requested_at = CURRENT_TIMESTAMP, available_at = CURRENT_TIMESTAMP,
                            updated_at = CURRENT_TIMESTAMP, last_error = NULL,
                            failed_at = NULL, ready_at = NULL, claim_at = NULL, claim_token = NULL
                        FROM eligible
                        WHERE embedding.chunk_id = eligible.id
                          AND embedding.model_identifier = :modelIdentifier
                          AND embedding.source_content_hash = eligible.content_hash
                          AND embedding.status = 'FAILED'
                        """)
                .param("serviceId", serviceId)
                .param("modelIdentifier", EmbeddingProperties.APPROVED_MODEL)
                .update();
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
                            JOIN active_code_chunk chunk ON chunk.id = embedding.chunk_id
                            JOIN indexed_file file ON file.id = chunk.indexed_file_id
                            JOIN service_catalog_entry c ON c.service_id = chunk.service_id AND c.repository_id = file.repository_id
                            JOIN registered_service s ON s.id = c.service_id
                            WHERE s.status = 'ACTIVE' AND c.last_indexing_status = 'SUCCEEDED'
                              AND embedding.source_content_hash = chunk.content_hash
                              AND embedding.status = 'PENDING' AND embedding.model_identifier = :modelIdentifier
                              AND embedding.available_at <= :claimedAt
                              AND (embedding.claim_at IS NULL OR embedding.claim_at < :staleBefore)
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
                            RETURNING embedding.id, embedding.chunk_id, embedding.model_identifier,
                                      embedding.attempt_count, embedding.available_at
                        )
                        SELECT claimed.id AS embedding_id,
                               claimed.chunk_id,
                               COALESCE(chunk.content, chunk.searchable_text) AS content,
                               chunk.content_hash,
                               claimed.model_identifier,
                               claimed.attempt_count
                        FROM claimed
                        JOIN active_code_chunk chunk ON chunk.id = claimed.chunk_id
                        ORDER BY claimed.available_at, claimed.id
                        """)
                .param("claimedAt", databaseTime(claimedAt))
                .param("staleBefore", databaseTime(staleBefore))
                .param("claimToken", claimToken)
                .param("modelIdentifier", EmbeddingProperties.APPROVED_MODEL)
                .param("limit", limit)
                .query((rs, row) -> new EmbeddingWork(
                        rs.getObject("embedding_id", UUID.class),
                        rs.getObject("chunk_id", UUID.class),
                        rs.getString("content"),
                        rs.getString("content_hash"),
                        rs.getString("model_identifier"),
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
                        """ + LIVE_CLAIM)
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
                        UPDATE chunk_embedding embedding
                        SET available_at = :availableAt,
                            last_error = :failureCode,
                            claim_token = NULL,
                            claim_at = NULL,
                            updated_at = CURRENT_TIMESTAMP
                        """ + LIVE_CLAIM)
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
                        UPDATE chunk_embedding embedding
                        SET status = 'FAILED',
                            embedding = NULL,
                            failed_at = :failedAt,
                            ready_at = NULL,
                            deleted_at = NULL,
                            last_error = :failureCode,
                            claim_token = NULL,
                            claim_at = NULL,
                            updated_at = :failedAt
                        """ + LIVE_CLAIM)
                .param("failedAt", databaseTime(failedAt))
                .param("failureCode", failureCode)
                .param("embeddingId", embeddingId)
                .param("claimToken", claimToken)
                .update() == 1;
    }

    private static java.time.OffsetDateTime databaseTime(Instant value) {
        return value.atOffset(ZoneOffset.UTC);
    }
}
