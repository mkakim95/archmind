package kz.kazdream.archmind.indexing.infrastructure.persistence;

import java.util.UUID;
import kz.kazdream.archmind.indexing.application.port.out.EmbeddingReadinessStore;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcEmbeddingReadinessStore implements EmbeddingReadinessStore {

    private final JdbcClient jdbc;

    public JdbcEmbeddingReadinessStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean hasUnreadyEmbeddings(UUID jobId) {
        return jdbc.sql("""
                        SELECT EXISTS (
                            SELECT 1
                            FROM indexing_job j
                            JOIN indexed_commit ic ON ic.id = j.indexed_commit_id
                            JOIN indexed_file f ON f.repository_id = ic.repository_id
                                AND f.retired_at IS NULL
                            JOIN code_chunk c ON c.indexed_file_id = f.id AND c.retired_at IS NULL
                            LEFT JOIN chunk_embedding e ON e.chunk_id = c.id
                            WHERE j.id = :jobId
                              AND (e.id IS NULL OR e.status <> 'READY')
                        )
                        """)
                .param("jobId", jobId)
                .query(Boolean.class)
                .single();
    }
}
