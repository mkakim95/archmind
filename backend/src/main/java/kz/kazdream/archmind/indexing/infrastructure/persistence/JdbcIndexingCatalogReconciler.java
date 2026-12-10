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
                        SET language = CASE latest.status
                                WHEN 'COMPLETED' THEN (
                                    SELECT property.property_value
                                    FROM indexed_commit_detected_property property
                                    WHERE property.indexed_commit_id = latest.indexed_commit_id
                                      AND property.property_key = 'PRIMARY_LANGUAGE'
                                )
                                ELSE catalog.language
                            END,
                            framework = CASE latest.status
                                WHEN 'COMPLETED' THEN (
                                    SELECT property.property_value
                                    FROM indexed_commit_detected_property property
                                    WHERE property.indexed_commit_id = latest.indexed_commit_id
                                      AND property.property_key = 'PRIMARY_FRAMEWORK'
                                )
                                ELSE catalog.framework
                            END,
                            framework_version = CASE latest.status
                                WHEN 'COMPLETED' THEN (
                                    SELECT property.property_value
                                    FROM indexed_commit_detected_property property
                                    WHERE property.indexed_commit_id = latest.indexed_commit_id
                                      AND property.property_key = 'FRAMEWORK_VERSION'
                                )
                                ELSE catalog.framework_version
                            END,
                            build_tool = CASE latest.status
                                WHEN 'COMPLETED' THEN (
                                    SELECT property.property_value
                                    FROM indexed_commit_detected_property property
                                    WHERE property.indexed_commit_id = latest.indexed_commit_id
                                      AND property.property_key = 'BUILD_TOOL'
                                )
                                ELSE catalog.build_tool
                            END,
                            technology_profile_commit_id = CASE latest.status
                                WHEN 'COMPLETED' THEN latest.indexed_commit_id
                                ELSE catalog.technology_profile_commit_id
                            END,
                            last_indexed_commit = CASE latest.status
                                WHEN 'COMPLETED' THEN latest.commit_sha
                                ELSE catalog.last_indexed_commit
                            END,
                            last_indexing_status = CASE latest.status
                                WHEN 'RUNNING' THEN 'RUNNING'
                                WHEN 'EMBEDDING_PENDING' THEN 'EMBEDDING_PENDING'
                                WHEN 'COMPLETED' THEN 'SUCCEEDED'
                                WHEN 'FAILED' THEN 'FAILED'
                                ELSE 'PENDING'
                            END,
                            updated_at = :at
                        FROM latest
                        WHERE catalog.indexed_branch_id = latest.branch_id
                        """)
                .param("at", databaseTime(supersededAt))
                .update();
    }
}
