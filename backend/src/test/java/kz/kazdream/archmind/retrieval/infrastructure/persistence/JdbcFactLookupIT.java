package kz.kazdream.archmind.retrieval.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;
import kz.kazdream.archmind.retrieval.application.port.in.FactLookup.Fact;
import kz.kazdream.archmind.source.application.SourceLinkService;
import kz.kazdream.archmind.source.infrastructure.github.GitHubSourceLinkBuilder;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

/** Opt-in PostgreSQL check against an empty, migrated test database. Fixtures are rolled back. */
class JdbcFactLookupIT {
    @Test
    void searchesPublishedFactsAndKeepsEachServiceRoleGrounded() throws Exception {
        var db = new DriverManagerDataSource(System.getenv("FACT_TEST_DB_URL"),
                System.getenv("FACT_TEST_DB_USER"), System.getenv("FACT_TEST_DB_PASSWORD"));
        var jdbc = JdbcClient.create(db);
        var lookup = new JdbcFactLookup(jdbc, new SourceLinkService(List.of(new GitHubSourceLinkBuilder())));
        String fixture = new ClassPathResource("retrieval/fact-search.sql").getContentAsString(StandardCharsets.UTF_8);
        new TransactionTemplate(new DataSourceTransactionManager(db)).executeWithoutResult(tx -> {
            tx.setRollbackOnly();
            jdbc.sql(fixture).update();
            var topics = lookup.search("RESOURCE.CHANGED", 0);
            assertThat(topics.hasMore()).isTrue();
            assertThat(topics.items()).hasSize(25);
            assertThat(topics.items().subList(0, 2)).extracting(Fact::name).containsOnly("resource.changed");
            assertThat(lookup.search("resource.changed", 25).items()).doesNotContainAnyElementsOf(topics.items());
            var tables = lookup.search("_", 0).items();
            assertThat(tables).extracting(Fact::name).containsExactly("resource_items", "resource_items");
            Fact reader = tables.getFirst();
            assertThat(reader.serviceName()).isEqualTo("consumer-service");
            assertThat(reader.usages().getFirst().role()).isEqualTo("READS_TABLE");
            assertThat(reader.usages().getFirst().source().url()).endsWith("/" + "a".repeat(40) + "/src/example.sql#L4-L8");
            assertThat(tables.getLast().usages().getFirst().role()).isEqualTo("WRITES_TABLE");
            assertThat(lookup.find(reader.id())).contains(reader);
            assertThat(lookup.search("/api/resources", 0).items()).hasSize(2);
            assertThat(lookup.search("%", 0).items()).isEmpty();
            assertThat(lookup.search("source-service", 0).items().getFirst().source().url())
                    .endsWith("/commit/" + "a".repeat(40));
            assertThat(topics.items().getFirst().usages().getFirst().role()).isEqualTo("CONSUMES_EVENT");
            assertThat(topics.items().get(1).usages().getFirst().role()).isEqualTo("PRODUCES_EVENT");

            jdbc.sql("UPDATE indexed_file SET status='RETIRED', retired_at=now() WHERE service_id=:id")
                    .param("id", reader.serviceId()).update();
            assertThat(lookup.find(reader.id())).isEmpty();
            assertThat(lookup.search("_", 0).items()).hasSize(1);
            jdbc.sql("UPDATE registered_service SET status='DISABLED' WHERE display_name='source-service'").update();
            assertThat(lookup.search("_", 0).items()).isEmpty();
        });
    }
}
