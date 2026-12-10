package kz.kazdream.archmind.knowledge.infrastructure.persistence;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import kz.kazdream.archmind.servicecatalog.application.port.out.KnowledgeSourceLifecyclePort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcKnowledgeSourceLifecycle implements KnowledgeSourceLifecyclePort {

    private final JdbcClient jdbc;

    public JdbcKnowledgeSourceLifecycle(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void retireRepository(UUID serviceId, UUID repositoryId, Instant retiredAt) {
        OffsetDateTime at = databaseTime(retiredAt);
        jdbc.sql("""
                        UPDATE chunk_embedding embedding
                        SET status = 'DELETED',
                            embedding = NULL,
                            deleted_at = :at,
                            ready_at = NULL,
                            failed_at = NULL,
                            last_error = NULL,
                            claim_token = NULL,
                            claim_at = NULL,
                            updated_at = :at
                        WHERE embedding.chunk_id IN (
                            SELECT chunk.id
                            FROM code_chunk chunk
                            JOIN indexed_file file ON file.id = chunk.indexed_file_id
                            WHERE file.service_id = :serviceId
                              AND file.repository_id = :repositoryId
                              AND file.retired_at IS NULL
                        )
                          AND embedding.status <> 'DELETED'
                        """)
                .param("at", at)
                .param("serviceId", serviceId)
                .param("repositoryId", repositoryId)
                .update();
        jdbc.sql("""
                        UPDATE evidence
                        SET retired_at = :at
                        WHERE service_id = :serviceId
                          AND repository_id = :repositoryId
                          AND retired_at IS NULL
                        """)
                .param("at", at)
                .param("serviceId", serviceId)
                .param("repositoryId", repositoryId)
                .update();
        jdbc.sql("""
                        UPDATE code_chunk chunk
                        SET retired_at = :at, updated_at = :at
                        FROM indexed_file file
                        WHERE file.id = chunk.indexed_file_id
                          AND file.service_id = :serviceId
                          AND file.repository_id = :repositoryId
                          AND chunk.retired_at IS NULL
                        """)
                .param("at", at)
                .param("serviceId", serviceId)
                .param("repositoryId", repositoryId)
                .update();
    }

    private static OffsetDateTime databaseTime(Instant value) {
        return value.atOffset(ZoneOffset.UTC);
    }
}
