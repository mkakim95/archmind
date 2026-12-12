package kz.kazdream.archmind.indexing.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Properties;
import java.util.UUID;
import kz.kazdream.archmind.indexing.domain.IndexingJobRequest;
import kz.kazdream.archmind.indexing.domain.IndexingJobType;
import kz.kazdream.archmind.indexing.domain.IndexingTrigger;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ClassPathResource;

class JdbcIndexUpgradeIT extends IndexDatabase {
    private static final String C = "c".repeat(40);
    private final JdbcLegacyIndexRecoveryStore recovery = new JdbcLegacyIndexRecoveryStore(jdbc);

    @Override
    @BeforeEach
    void seed() throws Exception {
        jdbc.sql("CREATE SCHEMA " + schema).update();
        var connection = new Properties();
        connection.setProperty("currentSchema", schema + ",public");
        db.setConnectionProperties(connection);
        migrate("36");
        jdbc.sql(new ClassPathResource("retrieval/chunk-availability.sql")
                .getContentAsString(StandardCharsets.UTF_8)).update();
        service = jdbc.sql("SELECT service_id FROM service_catalog_entry").query(UUID.class).single();
        jdbc.sql("UPDATE repository_branch SET head_commit_sha = :sha").param("sha", A).update();
        jdbc.sql("""
                WITH session AS (INSERT INTO chat_session(id) VALUES (gen_random_uuid()) RETURNING id),
                message AS (
                    INSERT INTO chat_message(id, session_id, sequence_no, role, content, response_mode, delivery_status)
                    SELECT gen_random_uuid(), id, 1, 'ASSISTANT', 'Resource', 'DIRECT', 'ANSWERED' FROM session
                    RETURNING id
                )
                INSERT INTO chat_message_evidence(message_id, evidence_id, citation_rank)
                SELECT message.id, evidence.id, 1 FROM message CROSS JOIN evidence WHERE evidence.start_line = 1
                """).update();
    }

    private void migrate(String version) {
        Flyway.configure().dataSource(db).defaultSchema(schema).target(version).load().migrate();
    }

    private void attempt(String before, String sha, String status) {
        jdbc.sql("""
                INSERT INTO repository_commit(id, repository_id, commit_sha)
                SELECT gen_random_uuid(), repository_id, :sha FROM service_catalog_entry
                ON CONFLICT DO NOTHING
                """).param("sha", sha).update();
        jdbc.sql("""
                INSERT INTO indexed_commit(id, service_id, repository_id, branch_id, commit_id, commit_sha, status, completed_at)
                SELECT gen_random_uuid(), c.service_id, c.repository_id, c.indexed_branch_id, r.id, r.commit_sha,
                       CASE WHEN :status = 'COMPLETED' THEN 'SUCCEEDED' ELSE 'PENDING' END,
                       CASE WHEN :status = 'COMPLETED' THEN now() END
                FROM service_catalog_entry c JOIN repository_commit r ON r.repository_id = c.repository_id
                WHERE r.commit_sha = :sha ON CONFLICT DO NOTHING
                """).param("status", status).param("sha", sha).update();
        jdbc.sql("""
                INSERT INTO indexing_job(id, indexed_commit_id, job_type, trigger_type, status,
                    idempotency_key, provider, provider_project_id, repository_url, branch_name,
                    before_commit_sha, attempt_count, claim_at, heartbeat_at, last_error, created_at, finished_at)
                SELECT gen_random_uuid(), ic.id, 'INCREMENTAL', 'WEBHOOK', :status,
                       ic.repository_id || ':' || ic.branch_id || ':' || ic.commit_sha,
                       r.provider, 1, r.remote_uri, 'main', :before,
                       CASE WHEN :status = 'ACCEPTED' THEN 0 ELSE 1 END,
                       CASE WHEN :status = 'RUNNING' THEN now() END,
                       CASE WHEN :status = 'RUNNING' THEN now() END,
                       CASE WHEN :status IN ('FAILED','CANCELLED','RETRYABLE','SUPERSEDED') THEN 'interrupted' END,
                       ic.created_at, CASE WHEN :status IN ('FAILED','CANCELLED','COMPLETED','SUPERSEDED') THEN now() END
                FROM indexed_commit ic JOIN source_repository r ON r.id = ic.repository_id WHERE ic.commit_sha = :sha
                """).param("status", status).param("sha", sha).param("before", before).update();
    }

    @ParameterizedTest
    @ValueSource(strings = {"RUNNING", "EMBEDDING_PENDING", "FAILED", "CANCELLED", "RETRYABLE", "SUPERSEDED", "COMPLETED"})
    void aPossiblyPartialAttemptBlocksQueuedChangesUntilForcedRecovery(String status) {
        attempt(A, B, status);
        if (status.equals("COMPLETED")) {
            jdbc.sql("UPDATE indexing_job SET total_files = 1, failed_files = 1").update();
        }
        attempt(A, C, "ACCEPTED");
        assertQuarantined(A);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void predecessorCompletedWhileItsSuccessorSuppressedCatalogPublication(boolean firstRun) {
        attempt(A, B, "COMPLETED");
        attempt(B, C, "ACCEPTED");
        jdbc.sql("UPDATE repository_branch SET head_commit_sha = :sha").param("sha", B).update();
        jdbc.sql("UPDATE service_catalog_entry SET last_indexing_status = 'PENDING'").update();
        if (firstRun) {
            jdbc.sql("UPDATE service_catalog_entry SET last_indexed_commit = NULL").update();
        }
        assertQuarantined(B);
        assertThat(jdbc.sql("SELECT count(*) FROM indexing_job WHERE status = 'COMPLETED'")
                .query(Integer.class).single()).isOne();
    }

    @Test
    void outOfOrderCompletionsCanLeaveCatalogBehindEvenWithNoQueuedJobs() {
        // The successor arrived first so the later accepted, already completed
        // predecessor suppressed the successor's catalog write on V36.
        attempt(A, B, "COMPLETED");
        attempt("d".repeat(40), A, "COMPLETED");
        jdbc.sql("UPDATE indexing_job SET created_at = now() WHERE indexed_commit_id IN "
                + "(SELECT id FROM indexed_commit WHERE commit_sha = :sha)").param("sha", A).update();
        jdbc.sql("UPDATE repository_branch SET head_commit_sha = :sha").param("sha", B).update();
        assertQuarantined(B);
        assertThat(jdbc.sql("""
                SELECT i.commit_sha FROM indexing_job j JOIN indexed_commit i ON i.id = j.indexed_commit_id
                WHERE j.status = 'COMPLETED'
                """).query(String.class).single()).isEqualTo(A);
    }

    @Test
    void aManualRequeueMayHaveErasedTheFailedAttemptAndItsCounters() {
        attempt(A, B, "ACCEPTED");
        jdbc.sql("UPDATE indexing_job SET job_type = 'FULL', trigger_type = 'MANUAL', created_at = now()").update();
        assertQuarantined(A);
    }

    @Test
    void aCleanFullRunAfterAnInterruptedAttemptKeepsThePublicationAndQueue() {
        attempt(A, B, "SUPERSEDED");
        attempt(A, A, "COMPLETED");
        jdbc.sql("UPDATE indexing_job SET job_type = 'FULL' WHERE status = 'COMPLETED'").update();
        attempt(A, C, "ACCEPTED");
        migrate("42");
        assertThat(jdbc.sql("SELECT count(*) FROM active_code_chunk").query(Integer.class).single()).isEqualTo(4);
        assertThat(claim().targetCommitSha()).isEqualTo(C);
    }

    @Test
    void aQueuedSameShaRefreshWithoutLaterWritesKeepsThePreviousIndexVisible() {
        attempt(A, A, "ACCEPTED");
        jdbc.sql("UPDATE indexing_job SET job_type = 'FULL', trigger_type = 'MANUAL', created_at = now()").update();
        jdbc.sql("UPDATE indexed_commit SET status = 'PENDING', completed_at = NULL").update();
        migrate("42");
        assertThat(jdbc.sql("SELECT count(*) FROM active_evidence").query(Integer.class).single()).isEqualTo(4);
        assertThat(claim().targetCommitSha()).isEqualTo(A);
    }

    @Test
    void sameShaRequeueAfterPartialFileWritesIsNotSafe() {
        attempt(A, A, "ACCEPTED");
        jdbc.sql("UPDATE indexed_file SET updated_at = now()").update();
        jdbc.sql("UPDATE indexing_job SET job_type = 'FULL', trigger_type = 'MANUAL', created_at = now()").update();
        jdbc.sql("UPDATE indexed_commit SET status = 'PENDING', completed_at = NULL").update();
        assertQuarantined(A);
    }

    @Test
    void respectsARecoveryCancelledBetweenUpgrades() {
        attempt(A, B, "FAILED");
        attempt(A, C, "ACCEPTED");
        migrate("37");
        jdbc.sql("""
                UPDATE indexing_job SET status = 'CANCELLED', failure_detail = last_error, last_error = 'CANCELLED_BY_OPERATOR'
                WHERE status = 'FAILED'
                """).update();
        migrate("42");
        assertThat(jdbc.sql("SELECT count(*) FROM active_evidence").query(Integer.class).single()).isZero();
        Instant now = Instant.now();
        assertThat(recovery.claimDue(now, now.plusSeconds(30))).isEmpty();
        assertThat(tx.execute(s -> jobs.claimNext(now, now.minusSeconds(120))).isEmpty()).isTrue();
    }

    private void assertQuarantined(String head) {
        migrate("42");
        assertThat(jdbc.sql("SELECT count(*) FROM active_evidence").query(Integer.class).single()).isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM active_code_chunk").query(Integer.class).single()).isZero();
        assertThat(jdbc.sql("""
                SELECT commit_sha FROM chat_message_evidence citation JOIN evidence e ON e.id = citation.evidence_id
                WHERE e.file_path = 'src/example.txt' AND e.start_line = 1 AND e.end_line = 1
                """).query(String.class).single()).isEqualTo(A);
        Instant now = Instant.now();
        assertThat(tx.execute(s -> jobs.claimNext(now, now.minusSeconds(120))).isEmpty()).isTrue();
        assertThat(recovery.claimDue(now, now.plusSeconds(30))).singleElement()
                .satisfies(source -> assertThat(source.lastIndexedCommit()).isEqualTo(head));
        var request = new IndexingJobRequest(service, SourceProvider.GITHUB, 1, "main", head, C,
                IndexingJobType.FULL, IndexingTrigger.MANUAL, now, now);
        tx.executeWithoutResult(s -> jobs.accept(request, now));
        assertThat(claim().requiresFullRefresh()).isTrue();
    }
}
