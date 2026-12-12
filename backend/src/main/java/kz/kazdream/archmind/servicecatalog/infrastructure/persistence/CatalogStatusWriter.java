package kz.kazdream.archmind.servicecatalog.infrastructure.persistence;

import java.time.Instant;
import java.util.UUID;
import kz.kazdream.archmind.servicecatalog.domain.IndexingStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
final class CatalogStatusWriter {

    private final JdbcClient jdbc;

    CatalogStatusWriter(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    boolean record(
            UUID jobId,
            UUID serviceId,
            UUID branchId,
            IndexingStatus status,
            String commitSha,
            Instant recordedAt) {
        return jdbc.sql("""
                        WITH candidate AS (
                            SELECT job.id,
                                   job.created_at,
                                   indexed.id AS indexed_commit_id,
                                   indexed.service_id,
                                   indexed.repository_id,
                                   indexed.branch_id
                            FROM indexing_job job
                            JOIN indexed_commit indexed ON indexed.id = job.indexed_commit_id
                            WHERE job.id = :jobId
                              AND indexed.service_id = :serviceId
                              AND indexed.branch_id = :branchId
                              AND indexed.commit_sha = :commitSha
                              AND (:status <> 'SUCCEEDED' OR (
                                  job.status = 'COMPLETED' AND indexed.status = 'SUCCEEDED'
                                  AND EXISTS (SELECT 1 FROM repository_branch b
                                              WHERE b.id = indexed.branch_id AND b.head_commit_sha = :commitSha
                                                AND b.status = 'ACTIVE')
                                  AND EXISTS (SELECT 1 FROM registered_service s
                                              WHERE s.id = indexed.service_id AND s.status = 'ACTIVE')
                              ))
                        ), target AS (
                            SELECT candidate.*
                            FROM candidate
                            WHERE :status = 'SUCCEEDED' OR NOT EXISTS (
                                SELECT 1
                                FROM indexing_job newer
                                JOIN indexed_commit newer_commit
                                  ON newer_commit.id = newer.indexed_commit_id
                                WHERE newer_commit.branch_id = candidate.branch_id
                                  AND (newer.created_at, newer.id) > (candidate.created_at, candidate.id)
                                  AND newer.status <> 'SUPERSEDED'
                            )
                        )
                        UPDATE service_catalog_entry catalog
                        SET language = CASE
                                WHEN :status = 'SUCCEEDED' THEN (
                                    SELECT property.property_value
                                    FROM indexed_commit_detected_property property
                                    WHERE property.indexed_commit_id = target.indexed_commit_id
                                      AND property.property_key = 'PRIMARY_LANGUAGE'
                                )
                                ELSE catalog.language
                            END,
                            framework = CASE
                                WHEN :status = 'SUCCEEDED' THEN (
                                    SELECT property.property_value
                                    FROM indexed_commit_detected_property property
                                    WHERE property.indexed_commit_id = target.indexed_commit_id
                                      AND property.property_key = 'PRIMARY_FRAMEWORK'
                                )
                                ELSE catalog.framework
                            END,
                            framework_version = CASE
                                WHEN :status = 'SUCCEEDED' THEN (
                                    SELECT property.property_value
                                    FROM indexed_commit_detected_property property
                                    WHERE property.indexed_commit_id = target.indexed_commit_id
                                      AND property.property_key = 'FRAMEWORK_VERSION'
                                )
                                ELSE catalog.framework_version
                            END,
                            build_tool = CASE
                                WHEN :status = 'SUCCEEDED' THEN (
                                    SELECT property.property_value
                                    FROM indexed_commit_detected_property property
                                    WHERE property.indexed_commit_id = target.indexed_commit_id
                                      AND property.property_key = 'BUILD_TOOL'
                                )
                                ELSE catalog.build_tool
                            END,
                            technology_profile_commit_id = CASE
                                WHEN :status = 'SUCCEEDED' THEN target.indexed_commit_id
                                ELSE catalog.technology_profile_commit_id
                            END,
                            last_indexed_commit = CASE
                                WHEN :status = 'SUCCEEDED' THEN :commitSha
                                ELSE catalog.last_indexed_commit
                            END,
                            last_indexing_status = :status,
                            publication_generation = catalog.publication_generation
                                + CASE WHEN :status = 'SUCCEEDED' THEN 1 ELSE 0 END,
                            updated_at = :recordedAt
                        FROM target
                        WHERE catalog.service_id = target.service_id
                          AND catalog.repository_id = target.repository_id
                          AND catalog.indexed_branch_id = target.branch_id
                          AND (catalog.last_indexed_commit IS NULL OR :status = 'SUCCEEDED')
                        """)
                .param("jobId", jobId)
                .param("serviceId", serviceId)
                .param("branchId", branchId)
                .param("status", status.name())
                .param("commitSha", commitSha)
                .param("recordedAt", CatalogJdbcMapper.databaseTime(recordedAt))
                .update() == 1;
    }
}
