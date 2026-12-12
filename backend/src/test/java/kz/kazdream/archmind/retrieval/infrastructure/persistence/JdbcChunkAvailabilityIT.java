package kz.kazdream.archmind.retrieval.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

/** Opt-in PostgreSQL check against a migrated test database. Fixtures are rolled back. */
class JdbcChunkAvailabilityIT {
    @Test
    void searchesAllPublishedTextButOnlyCurrentReadyVectors() throws Exception {
        var db = new DriverManagerDataSource(System.getenv("FACT_TEST_DB_URL"),
                System.getenv("FACT_TEST_DB_USER"), System.getenv("FACT_TEST_DB_PASSWORD"));
        var jdbc = JdbcClient.create(db);
        var queries = new ChunkRetrievalQueries(jdbc, new RetrievalEvidenceLoader(jdbc));
        String fixture = new ClassPathResource("retrieval/chunk-availability.sql")
                .getContentAsString(StandardCharsets.UTF_8);
        new TransactionTemplate(new DataSourceTransactionManager(db)).executeWithoutResult(tx -> {
            tx.setRollbackOnly();
            jdbc.sql(fixture).update();
            UUID id = jdbc.sql("SELECT id FROM registered_service WHERE stable_key = 'source-service'")
                    .query(UUID.class).single();
            float[] vector = new float[768];
            vector[0] = 1;
            assertThat(queries.searchText("resource", Set.of(id), 10)).hasSize(4)
                    .allSatisfy(chunk -> assertThat(chunk.evidence()).singleElement().satisfies(source -> {
                        assertThat(source.repository()).isEqualTo("source-service");
                        assertThat(source.commitSha()).isEqualTo("a".repeat(40));
                        assertThat(source.filePath()).isEqualTo("src/example.txt");
                        assertThat(source.endLine()).isEqualTo(source.startLine());
                        assertThat(chunk.content()).isEqualTo("resource " + source.startLine());
                    }));
            assertThat(queries.searchSemantic(vector, Set.of(id), 10)).hasSize(1)
                    .extracting(chunk -> chunk.content()).containsExactly("resource 4");

            var outsideScope = Set.of(UUID.randomUUID());
            assertThat(queries.searchText("resource", outsideScope, 10)).isEmpty();
            assertThat(queries.searchSemantic(vector, outsideScope, 10)).isEmpty();

            Object published = tx.createSavepoint();
            jdbc.sql("""
                    UPDATE chunk_embedding SET source_content_hash = repeat('f', 64)
                    WHERE status = 'READY' AND chunk_id IN (SELECT id FROM code_chunk WHERE service_id = :id)
                    """).param("id", id).update();
            assertThat(queries.searchSemantic(vector, Set.of(id), 10)).isEmpty();
            assertThat(queries.searchText("resource", Set.of(id), 10)).hasSize(4);
            tx.rollbackToSavepoint(published);

            jdbc.sql("""
                    UPDATE chunk_embedding SET model_identifier = 'other-model'
                    WHERE status = 'READY' AND chunk_id IN (SELECT id FROM code_chunk WHERE service_id = :id)
                    """).param("id", id).update();
            assertThat(queries.searchSemantic(vector, Set.of(id), 10)).isEmpty();
            assertThat(queries.searchText("resource", Set.of(id), 10)).hasSize(4);
            tx.rollbackToSavepoint(published);

            jdbc.sql("UPDATE registered_service SET status = 'DISABLED' WHERE id = :id").param("id", id).update();
            assertThat(queries.searchText("resource", Set.of(id), 10)).isEmpty();
            tx.rollbackToSavepoint(published);

            jdbc.sql("UPDATE service_catalog_entry SET last_indexing_status = 'FAILED' WHERE service_id = :id")
                    .param("id", id).update();
            assertThat(queries.searchText("resource", Set.of(id), 10)).isEmpty();
            tx.rollbackToSavepoint(published);

            jdbc.sql("UPDATE indexed_file SET status = 'RETIRED', retired_at = now() WHERE service_id = :id")
                    .param("id", id).update();
            assertThat(queries.searchSemantic(vector, Set.of(id), 10)).isEmpty();
            assertThat(queries.searchText("resource", Set.of(id), 10)).isEmpty();
        });
    }
}
