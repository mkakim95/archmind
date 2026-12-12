-- A row with no declarations or inputs is distinct from an unverified pre-upgrade file.
CREATE TABLE analysis_context (
    indexed_file_id uuid PRIMARY KEY REFERENCES indexed_file(id) ON DELETE CASCADE,
    signature text NOT NULL,
    declarations jsonb NOT NULL CHECK (jsonb_typeof(declarations) = 'array'),
    supports jsonb NOT NULL CHECK (jsonb_typeof(supports) = 'array')
);

CREATE TABLE analysis_input (
    indexed_file_id uuid NOT NULL REFERENCES analysis_context(indexed_file_id) ON DELETE CASCADE,
    repository_id uuid NOT NULL,
    namespace text NOT NULL,
    input_key text NOT NULL,
    state text NOT NULL CHECK (state IN ('MISSING','UNRESOLVED','AMBIGUOUS','RESOLVED')),
    signature varchar(64) NOT NULL,
    origins jsonb NOT NULL CHECK (jsonb_typeof(origins) = 'array')
);

-- Arbitrarily long keys cannot go directly into a btree.
CREATE INDEX idx_analysis_input_lookup ON analysis_input(repository_id, namespace, md5(input_key));
CREATE INDEX idx_analysis_input_file ON analysis_input(indexed_file_id);

-- A joint claim is owned by its consuming file, while the ordinary evidence FK
-- still pins each supporting observation to the actual contributing file.
ALTER TABLE evidence ADD COLUMN analysis_owner_id uuid REFERENCES indexed_file(id) ON DELETE CASCADE;
CREATE INDEX idx_evidence_analysis_owner ON evidence (analysis_owner_id) WHERE analysis_owner_id IS NOT NULL;

-- A V36 retry could write live files before supersession. A manual requeue
-- could also erase the failed attempt and reset its counters. Preserve V37
-- recovery decisions, including a cancelled or terminally failed rebuild.
WITH legacy AS (
    SELECT b.id AS branch_id, j.id AS job_id, j.status, j.created_at, j.updated_at,
           b.head_commit_sha IS DISTINCT FROM c.last_indexed_commit
               AND (j.status = 'ACCEPTED' OR ic.commit_sha = b.head_commit_sha) AS unpublished_head,
           j.status = 'SUPERSEDED' AND j.attempt_count > 0 AS interrupted,
           j.status = 'ACCEPTED' AND j.trigger_type = 'MANUAL' AND j.created_at > ic.created_at
               AND (ic.commit_sha IS DISTINCT FROM b.head_commit_sha OR EXISTS (
                   -- Keep intact queued same-SHA refreshes. Include retired paths
                   -- when checking for writes after the last branch advance.
                   SELECT 1 FROM indexed_file f
                   WHERE f.repository_id = c.repository_id AND f.updated_at > b.updated_at
               )) AS requeued
    FROM service_catalog_entry c
    JOIN repository_branch b ON b.id = c.indexed_branch_id
    JOIN indexed_commit ic ON ic.branch_id = b.id
    JOIN indexing_job j ON j.indexed_commit_id = ic.id
    WHERE c.publication_generation = 0 AND j.claim_token IS NULL
      AND NOT EXISTS (
          SELECT 1 FROM indexing_job prior JOIN indexed_commit i ON i.id = prior.indexed_commit_id
          WHERE i.branch_id = b.id
            AND (prior.last_error = 'LEGACY_REINDEX_REQUIRED'
                 OR split_part(prior.failure_detail, chr(10), 1) = 'LEGACY_REINDEX_REQUIRED')
      )
), candidates AS (
    -- A newer delivery could suppress the catalog write even when the
    -- predecessor advanced the branch. Prefer a queued recovery marker to
    -- changing the unpublished completion if its successor is still pending.
    SELECT DISTINCT ON (branch_id) branch_id, job_id
    FROM legacy
    WHERE unpublished_head OR ((interrupted OR requeued) AND NOT EXISTS (
        SELECT 1 FROM indexing_job done JOIN indexed_commit published ON published.id = done.indexed_commit_id
        WHERE published.branch_id = legacy.branch_id AND done.job_type = 'FULL'
          AND done.status = 'COMPLETED' AND done.failed_files = 0 AND published.status = 'SUCCEEDED'
          AND done.finished_at > legacy.updated_at
    ))
    ORDER BY branch_id, (status = 'COMPLETED'), created_at DESC, job_id DESC
), quarantined AS (
    UPDATE indexing_job j SET status = 'FAILED', last_error = 'LEGACY_REINDEX_REQUIRED',
           claim_at = NULL, heartbeat_at = NULL, updated_at = now(), finished_at = now(), available_at = now()
    FROM candidates WHERE j.id = candidates.job_id RETURNING candidates.branch_id
)
UPDATE service_catalog_entry SET last_indexed_commit = NULL, last_indexing_status = 'FAILED',
    technology_profile_commit_id = NULL, language = NULL, framework = NULL, framework_version = NULL,
    build_tool = NULL, updated_at = now()
WHERE indexed_branch_id IN (SELECT branch_id FROM quarantined);
