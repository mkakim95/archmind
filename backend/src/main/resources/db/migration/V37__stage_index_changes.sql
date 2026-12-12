ALTER TABLE indexing_job ADD COLUMN claim_token uuid,
                         ADD COLUMN lease_duration interval;
ALTER TABLE service_catalog_entry ADD COLUMN publication_generation bigint NOT NULL DEFAULT 0;

CREATE TABLE index_stage (
    job_id uuid REFERENCES indexing_job(id) ON DELETE CASCADE,
    claim_token uuid NOT NULL,
    path text NOT NULL CHECK (path <> ''),
    action text NOT NULL CHECK (action IN ('DELETE', 'REPLACE')),
    payload jsonb,
    PRIMARY KEY (job_id, claim_token, path),
    CHECK ((action = 'DELETE') = (payload IS NULL))
);

-- A source publication and an asynchronous projection have independent generations.
-- The same commit can be reanalysed, and a peer can request a relink without a new source.
ALTER TABLE architecture_projection_frontier ADD COLUMN publication_generation bigint NOT NULL DEFAULT 0;

CREATE VIEW published_service_revision AS
SELECT c.service_id, c.repository_id, c.indexed_branch_id, c.publication_generation, i.id AS indexed_commit_id
FROM service_catalog_entry c
JOIN registered_service s ON s.id = c.service_id AND s.status = 'ACTIVE'
JOIN source_repository r ON r.id = c.repository_id AND r.status = 'REGISTERED'
JOIN indexed_commit i ON i.service_id = c.service_id AND i.repository_id = c.repository_id
    AND i.branch_id = c.indexed_branch_id AND i.commit_sha = c.last_indexed_commit
WHERE c.last_indexing_status = 'SUCCEEDED' AND i.status = 'SUCCEEDED';

-- Unchanged files may cite a previous immutable commit on the current branch.
-- The historical evidence tables remain accessible to saved chat citations.
CREATE VIEW published_indexed_file AS
SELECT f.id
FROM indexed_file f
JOIN indexed_commit original ON original.id = f.indexed_commit_id
JOIN published_service_revision p ON p.service_id = f.service_id AND p.repository_id = f.repository_id
    AND p.indexed_branch_id = original.branch_id
WHERE f.retired_at IS NULL AND f.status = 'INDEXED';

CREATE OR REPLACE VIEW active_evidence AS
SELECT e.* FROM evidence e
JOIN published_indexed_file f ON f.id = e.indexed_file_id
WHERE e.retired_at IS NULL;

CREATE OR REPLACE VIEW active_code_chunk AS
SELECT chunk.* FROM code_chunk chunk
JOIN published_indexed_file f ON f.id = chunk.indexed_file_id
WHERE chunk.retired_at IS NULL;

CREATE OR REPLACE VIEW active_service_resource_interaction AS
SELECT interaction.*
FROM service_resource_interaction interaction
JOIN architecture_projection_frontier frontier ON frontier.service_id = interaction.service_id
JOIN architecture_projection_contract contract ON contract.id = 1
JOIN published_service_revision p ON p.service_id = interaction.service_id
    AND p.indexed_commit_id = interaction.indexed_commit_id
    AND p.publication_generation = frontier.publication_generation
WHERE frontier.status = 'READY'
  AND frontier.indexed_commit_id = interaction.indexed_commit_id
  AND frontier.analysis_contract_version = contract.analysis_contract_version
  AND frontier.resolver_set_version = contract.resolver_set_version
  AND NOT EXISTS (
      SELECT 1
      FROM unnest(interaction.required_evidence_roles) required(role)
      WHERE NOT EXISTS (
          SELECT 1
          FROM service_resource_interaction_evidence support
          JOIN active_evidence evidence ON evidence.id = support.evidence_id
          WHERE support.interaction_id = interaction.id
            AND support.support_role = required.role
      )
  );

-- Before staging existed, even a cancelled attempt could have mutated live rows.
-- Only a later successful, error-free full rebuild proves that such writes are gone.
WITH unsafe AS (
    SELECT j.id, ic.branch_id
    FROM indexing_job j JOIN indexed_commit ic ON ic.id = j.indexed_commit_id
    WHERE (j.status IN ('RUNNING','EMBEDDING_PENDING','RETRYABLE','FAILED','CANCELLED')
           OR (j.status = 'COMPLETED' AND j.failed_files > 0))
      AND NOT EXISTS (
          SELECT 1 FROM indexing_job done JOIN indexed_commit published ON published.id = done.indexed_commit_id
          WHERE published.branch_id = ic.branch_id AND done.job_type = 'FULL'
            AND done.status = 'COMPLETED' AND done.failed_files = 0 AND published.status = 'SUCCEEDED'
            AND done.finished_at > j.updated_at
      )
), quarantined AS (
    UPDATE indexing_job j SET status = 'FAILED', last_error = 'LEGACY_REINDEX_REQUIRED',
           claim_at = NULL, heartbeat_at = NULL, updated_at = now(), finished_at = now(), available_at = now()
    FROM unsafe WHERE unsafe.id = j.id RETURNING unsafe.branch_id
)
UPDATE service_catalog_entry SET last_indexed_commit = NULL, last_indexing_status = 'FAILED',
    technology_profile_commit_id = NULL, language = NULL, framework = NULL, framework_version = NULL,
    build_tool = NULL, updated_at = now()
WHERE indexed_branch_id IN (SELECT branch_id FROM quarantined);

-- A queued refresh could have reset the status of an otherwise intact published SHA.
UPDATE indexed_commit i SET status = 'SUCCEEDED', completed_at = coalesce(i.completed_at, now())
FROM service_catalog_entry c WHERE c.indexed_branch_id = i.branch_id AND c.last_indexed_commit = i.commit_sha
  AND i.status = 'PENDING';
UPDATE service_catalog_entry SET last_indexing_status = 'SUCCEEDED' WHERE last_indexed_commit IS NOT NULL;
