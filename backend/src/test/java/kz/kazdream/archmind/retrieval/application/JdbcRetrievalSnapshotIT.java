package kz.kazdream.archmind.retrieval.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.llm.EmbeddingProperties;
import kz.kazdream.archmind.retrieval.application.port.out.RetrievalQueryPort;
import kz.kazdream.archmind.retrieval.application.port.out.RetrievalQueryPort.RetrievalCandidate;
import kz.kazdream.archmind.retrieval.domain.RetrievalRequest;
import kz.kazdream.archmind.retrieval.domain.RetrievalResult;
import kz.kazdream.archmind.retrieval.domain.RetrievalResultType;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class JdbcRetrievalSnapshotIT {
    @EnableTransactionManagement
    static class Transactions {}

    @Test
    void retrievesFromOneSnapshotAcrossAConcurrentCommitWithoutHoldingItForEmbedding() {
        var db = new DriverManagerDataSource(System.getenv("FACT_TEST_DB_URL"),
                System.getenv("FACT_TEST_DB_USER"), System.getenv("FACT_TEST_DB_PASSWORD"));
        var reader = JdbcClient.create(db);
        var writer = JdbcClient.create(new DriverManagerDataSource(System.getenv("FACT_TEST_DB_URL"),
                System.getenv("FACT_TEST_DB_USER"), System.getenv("FACT_TEST_DB_PASSWORD")));
        var id = UUID.randomUUID();
        String table = "snapshot_" + id.toString().replace("-", "");
        try (var beans = new AnnotationConfigApplicationContext()) {
            beans.register(Transactions.class, RetrievalSnapshot.class);
            beans.registerBean(DataSourceTransactionManager.class, () -> new DataSourceTransactionManager(db));
            beans.refresh();
            writer.sql("CREATE TABLE " + table + " AS SELECT 'A'::text AS revision").update();
            var queries = mock(RetrievalQueryPort.class);
            var properties = mock(EmbeddingProperties.class);
            when(properties.enabled()).thenReturn(true);
            String select = "SELECT revision FROM " + table;
            when(queries.findRelations(any(), any(), anyInt())).thenAnswer(call -> {
                var revision = reader.sql(select).query(String.class).single();
                writer.sql("UPDATE " + table + " SET revision='B'").update();
                return List.of(new RetrievalCandidate("relation", id, RetrievalResultType.GRAPH_RELATION,
                        1, "relation", revision, List.of()));
            });
            when(queries.searchText(any(), any(), anyInt())).thenAnswer(call -> List.of(
                    new RetrievalCandidate("text", id, RetrievalResultType.TEXT_MATCH,
                            1, "text", reader.sql(select).query(String.class).single(), List.of())));
            var service = new HybridRetrievalService(queries, input -> {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                return List.of(new float[768]);
            }, properties, RetrievalIntentRegistry.defaults(), null, null, beans.getBean(RetrievalSnapshot.class));
            var response = service.retrieve(RetrievalRequest.defaults("explain resource processing", Set.of(id)));
            assertThat(response.results()).extracting(RetrievalResult::content).containsExactly("A", "A");
            assertThat(reader.sql(select).query(String.class).single()).isEqualTo("B");
        } finally {
            writer.sql("DROP TABLE IF EXISTS " + table).update();
        }
    }
}
