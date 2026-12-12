package kz.kazdream.archmind.servicecatalog.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.UUID;
import kz.kazdream.archmind.linking.infrastructure.persistence.JdbcProjectionReadinessQueryAdapter;
import kz.kazdream.archmind.llm.EmbeddingProperties;
import kz.kazdream.archmind.llm.application.port.out.EmbeddingCoverageStore.Coverage;
import kz.kazdream.archmind.llm.infrastructure.JdbcEmbeddingWorkStore;
import kz.kazdream.archmind.servicecatalog.application.ServiceCatalogService;
import kz.kazdream.archmind.servicecatalog.application.port.in.ServiceCatalogUseCase;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;

class JdbcServiceIndexingStatusIT {
    @Test
    void readsPublishedCoverageEvenWhenAWebhookQueuesWorkAfterTheCatalogRead() throws Exception {
        var db = dataSource();
        var transactions = new DataSourceTransactionManager(db);
        var jdbc = JdbcClient.create(db);
        var catalog = new JdbcServiceCatalogRepository(jdbc);
        var properties = mock(EmbeddingProperties.class);
        when(properties.enabled()).thenReturn(true);
        var embeddings = new JdbcEmbeddingWorkStore(jdbc, properties);
        // A distinct data source commits outside the reader's transaction, without timing assumptions.
        var webhook = JdbcClient.create(dataSource());
        var projection = new JdbcProjectionReadinessQueryAdapter(jdbc) {
            @Override
            public ProjectionStatus status(UUID serviceId) {
                webhook.sql("""
                        UPDATE service_catalog_entry SET last_indexing_status = 'PENDING'
                        WHERE service_id = :id AND last_indexing_status = 'SUCCEEDED'
                        """).param("id", serviceId).update();
                return super.status(serviceId);
            }
        };
        var proxy = new ProxyFactory(new ServiceCatalogService(
                catalog, null, null, null, null, null, projection, embeddings, kz.kazdream.archmind.linking.application.port.in.ArchitectureReconciliationRequestPort.noop(),
                Clock.systemUTC()));
        var advice = new TransactionInterceptor();
        advice.setTransactionManager(transactions);
        advice.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());
        proxy.addAdvice(advice);
        var services = (ServiceCatalogUseCase) proxy.getProxy();

        String fixture = new ClassPathResource("retrieval/chunk-availability.sql")
                .getContentAsString(StandardCharsets.UTF_8);
        UUID id = new TransactionTemplate(transactions).execute(tx -> {
            jdbc.sql(fixture).update();
            return jdbc.sql("SELECT id FROM registered_service WHERE stable_key = 'source-service'")
                    .query(UUID.class).single();
        });
        try {
            var published = services.getIndexingStatus(id);
            assertThat(published.lastIndexedCommit()).isEqualTo("a".repeat(40));
            assertThat(published.lastIndexingStatus()).isEqualTo("SUCCEEDED");
            assertThat(published.embeddingCoverage()).isEqualTo(new Coverage(true, 4, 1, 1, 1));

            var queued = services.getIndexingStatus(id);
            assertThat(queued.lastIndexingStatus()).isEqualTo("PENDING");
            assertThat(queued.embeddingCoverage()).isEqualTo(new Coverage(true, 0, 0, 0, 0));
        } finally {
            catalog.deleteById(id);
        }
    }

    private static DriverManagerDataSource dataSource() {
        return new DriverManagerDataSource(System.getenv("FACT_TEST_DB_URL"),
                System.getenv("FACT_TEST_DB_USER"), System.getenv("FACT_TEST_DB_PASSWORD"));
    }
}
