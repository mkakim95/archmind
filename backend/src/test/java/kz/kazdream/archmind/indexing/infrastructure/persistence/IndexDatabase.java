package kz.kazdream.archmind.indexing.infrastructure.persistence;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import kz.kazdream.archmind.indexing.domain.*;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

/** Committed fixtures in a private schema so independent readers can observe transaction boundaries. */
public abstract class IndexDatabase {
    static final String A = "a".repeat(40), B = "b".repeat(40);
    final String schema = "stage_" + UUID.randomUUID().toString().replace("-", "");
    protected final DriverManagerDataSource db = new DriverManagerDataSource(System.getenv("FACT_TEST_DB_URL"),
            System.getenv("FACT_TEST_DB_USER"), System.getenv("FACT_TEST_DB_PASSWORD"));
    protected final TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(db));
    protected final JdbcClient jdbc = JdbcClient.create(db);
    final JdbcIndexingJobRepository jobs = new JdbcIndexingJobRepository(jdbc);
    final JdbcIndexStage stage = new JdbcIndexStage(jdbc);
    protected UUID service;

    @BeforeEach
    void seed() throws Exception {
        jdbc.sql("CREATE SCHEMA " + schema).update();
        var connection = new java.util.Properties();
        connection.setProperty("currentSchema", schema + ",public");
        db.setConnectionProperties(connection);
        Flyway.configure().dataSource(db).defaultSchema(schema).load().migrate();
        jdbc.sql(new ClassPathResource("retrieval/chunk-availability.sql")
                .getContentAsString(StandardCharsets.UTF_8)).update();
        service = jdbc.sql("SELECT service_id FROM service_catalog_entry").query(UUID.class).single();
        jdbc.sql("UPDATE repository_branch SET head_commit_sha = :sha").param("sha", A).update();
    }

    @AfterEach
    void dropSchema() {
        jdbc.sql("DROP SCHEMA " + schema + " CASCADE").update();
    }

    IndexingJobRequest incremental(String from, String to) {
        return new IndexingJobRequest(service, SourceProvider.GITHUB, 1, "main", from, to,
                IndexingJobType.INCREMENTAL, IndexingTrigger.WEBHOOK, Instant.now(), Instant.now());
    }

    IndexingJob claim() {
        Instant now = Instant.now();
        return tx.execute(status -> jobs.claimNext(now, now.minusSeconds(120)).orElseThrow());
    }
}
