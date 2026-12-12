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
