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

/** Run against an empty migrated PostgreSQL with FACT_TEST_DB_* (same as JdbcFactLookupIT). */
class JdbcScopeNeighborLookupIT {
    @Test
    void suggestsOnlyCurrentConfirmedOppositeEndpointsInEitherDirection() throws Exception {
        var db = new DriverManagerDataSource(System.getenv("FACT_TEST_DB_URL"),
                System.getenv("FACT_TEST_DB_USER"), System.getenv("FACT_TEST_DB_PASSWORD"));
        var jdbc = JdbcClient.create(db);
        var lookup = new JdbcScopeNeighborLookup(jdbc);
        var catalog = new ClassPathResource("retrieval/fact-search.sql").getContentAsString(StandardCharsets.UTF_8);
        var projection = new ClassPathResource("retrieval/scope-neighbors.sql").getContentAsString(StandardCharsets.UTF_8);
        new TransactionTemplate(new DataSourceTransactionManager(db)).executeWithoutResult(tx -> {
            tx.setRollbackOnly();
            jdbc.sql(catalog).update();
            jdbc.sql(projection).update();
            var ids = jdbc.sql("SELECT id FROM registered_service ORDER BY display_name").query(UUID.class).list();
            var consumer = ids.getFirst();
            var source = ids.getLast();
            assertThat(lookup.find(Set.of(source))).singleElement().satisfies(n -> {
                assertThat(n.serviceId()).isEqualTo(consumer);
                assertThat(n.selectedServiceId()).isEqualTo(source);
                assertThat(n.resourceName()).isEqualTo("resource.changed");
                assertThat(n.selectedInteractionId()).isNotEqualTo(n.neighborInteractionId());
            });
            assertThat(lookup.find(Set.of(consumer))).singleElement().satisfies(n -> assertThat(n.serviceId()).isEqualTo(source));
            assertThat(lookup.find(Set.of(consumer, source))).isEmpty();

            jdbc.sql("UPDATE service_resource_interaction SET status='PROBABLE' WHERE service_id=:id")
                    .param("id", source).update();
            assertThat(lookup.find(Set.of(consumer))).isEmpty();
            jdbc.sql("UPDATE service_resource_interaction SET status='CONFIRMED', attributes=jsonb_build_object('direction','RESOURCE_TO_SERVICE') WHERE service_id=:id")
                    .param("id", source).update();
            assertThat(lookup.find(Set.of(consumer))).isEmpty();
            jdbc.sql("UPDATE service_resource_interaction SET attributes=jsonb_build_object('direction','SERVICE_TO_RESOURCE') WHERE service_id=:id")
                    .param("id", source).update();
            jdbc.sql("UPDATE indexed_file SET status='RETIRED', retired_at=now() WHERE service_id=:id")
                    .param("id", consumer).update();
            assertThat(lookup.find(Set.of(source))).isEmpty();
        });
    }
}
