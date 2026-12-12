package kz.kazdream.archmind.indexing.infrastructure.persistence;

import static kz.kazdream.archmind.indexing.infrastructure.persistence.IndexingPersistenceSupport.databaseTime;

import java.time.Instant;
import org.springframework.jdbc.core.simple.JdbcClient;

final class JdbcIndexingCatalogReconciler {

    private final JdbcClient jdbc;

    JdbcIndexingCatalogReconciler(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void reconcileAfterSupersession(Instant supersededAt) {
        jdbc.sql("""
                        WITH affected_branch AS (
                            SELECT DISTINCT indexed.branch_id
                            FROM indexing_job job
                            JOIN indexed_commit indexed ON indexed.id = job.indexed_commit_id
                            WHERE job.status = 'SUPERSEDED'
                              AND job.last_error = 'SUPERSEDED_BY_NEWER_BRANCH_FRONTIER'
                              AND job.finished_at = :at
                        ), latest AS (
                            SELECT DISTINCT ON (indexed.branch_id)
                                   indexed.branch_id,
                                   indexed.id AS indexed_commit_id,
                                   indexed.commit_sha,
                                   job.status
                            FROM indexing_job job
                            JOIN indexed_commit indexed ON indexed.id = job.indexed_commit_id
                            JOIN affected_branch affected ON affected.branch_id = indexed.branch_id
                            WHERE job.status <> 'SUPERSEDED'
                            ORDER BY indexed.branch_id, job.created_at DESC, job.id DESC
                        )
                        UPDATE service_catalog_entry catalog
                        SET last_indexing_status = CASE latest.status
                                WHEN 'RUNNING' THEN 'RUNNING'
                                WHEN 'COMPLETED' THEN 'SUCCEEDED'
                                WHEN 'FAILED' THEN 'FAILED'
                                ELSE 'PENDING'
                            END,
                            updated_at = :at
                        FROM latest
                        WHERE catalog.indexed_branch_id = latest.branch_id AND catalog.last_indexed_commit IS NULL
                          AND latest.status <> 'COMPLETED'
                        """)
                .param("at", databaseTime(supersededAt))
                .update();
    }
}
