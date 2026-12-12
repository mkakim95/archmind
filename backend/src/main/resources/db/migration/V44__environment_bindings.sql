CREATE TABLE environment_binding (
    id uuid PRIMARY KEY,
    environment varchar(63) NOT NULL,
    application_service_id uuid NOT NULL,
    application_repository_id uuid NOT NULL,
    deployment_service_id uuid NOT NULL,
    deployment_repository_id uuid NOT NULL,
    capability varchar(64) NOT NULL,
    selectors jsonb NOT NULL CHECK (jsonb_typeof(selectors) = 'object' AND octet_length(selectors::text) <= 16384),
    configuration_digest varchar(64) NOT NULL CHECK (configuration_digest ~ '^[a-f0-9]{64}$'),
    UNIQUE (application_service_id, environment),
    CHECK (application_service_id <> deployment_service_id),
    FOREIGN KEY (application_repository_id, application_service_id)
        REFERENCES source_repository(id, service_id) ON DELETE CASCADE,
    FOREIGN KEY (deployment_repository_id, deployment_service_id)
        REFERENCES source_repository(id, service_id) ON DELETE CASCADE
);

ALTER TABLE service_catalog_entry ADD COLUMN deployment_only boolean NOT NULL DEFAULT false;

-- Environment inputs still publish revisions, but only applications participate in
-- architecture projections, evidence search, chunk retrieval and embedding work.
CREATE VIEW published_application_revision AS
SELECT p.* FROM published_service_revision p
JOIN service_catalog_entry c ON c.service_id = p.service_id
WHERE NOT c.deployment_only;

CREATE OR REPLACE VIEW published_indexed_file AS
SELECT f.id
FROM indexed_file f
JOIN indexed_commit original ON original.id = f.indexed_commit_id
JOIN published_application_revision p ON p.service_id = f.service_id AND p.repository_id = f.repository_id
    AND p.indexed_branch_id = original.branch_id
WHERE f.retired_at IS NULL AND f.status = 'INDEXED';
