package kz.kazdream.archmind.indexing.infrastructure.persistence;

/** Shared candidate predicate for claims and non-locking queue measurements. */
public final class IndexingEligibility {
    private IndexingEligibility() {}

    public static final String UNRECOVERED = JdbcLegacyIndexRecoveryStore.UNRECOVERED;

    public static final String PREDECESSOR_MATCH = """
            (
                (job.job_type = 'FULL' AND (
                    repo_branch.head_commit_sha IS NOT DISTINCT FROM job.before_commit_sha
                    OR (job.trigger_type = 'MANUAL' AND repo_branch.head_commit_sha = indexed.commit_sha)
                ))
                OR (
                    job.job_type = 'INCREMENTAL'
                    AND job.before_commit_sha IS NOT NULL
                    AND job.before_commit_sha = repo_branch.head_commit_sha
                )
            )
            """;

    public static final String FROM_AND_WHERE = """
            FROM indexing_job job
            JOIN indexed_commit indexed ON indexed.id = job.indexed_commit_id
            JOIN repository_branch repo_branch ON repo_branch.id = indexed.branch_id
            JOIN service_catalog_entry catalog
              ON catalog.service_id = indexed.service_id
             AND catalog.repository_id = indexed.repository_id
             AND catalog.indexed_branch_id = indexed.branch_id
            JOIN registered_service service ON service.id = indexed.service_id
            WHERE repo_branch.status = 'ACTIVE'
              AND service.status = 'ACTIVE'
              AND (catalog.last_indexed_commit IS NOT NULL
                  OR job.last_error = :legacy
                  OR NOT EXISTS (
                      SELECT 1 FROM unrecovered u WHERE u.branch_id = indexed.branch_id
                  ))
              AND
            """ + PREDECESSOR_MATCH + """
              AND NOT EXISTS (
                  SELECT 1
                  FROM indexing_job active
                  JOIN indexed_commit active_commit
                    ON active_commit.id = active.indexed_commit_id
                  WHERE active.id <> job.id
                    AND active_commit.branch_id = indexed.branch_id
                    AND active.status = 'RUNNING'
              )
            """;
}
