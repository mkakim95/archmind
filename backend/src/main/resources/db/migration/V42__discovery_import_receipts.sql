CREATE TABLE discovery_import (
    id uuid PRIMARY KEY,
    scan_id uuid NOT NULL REFERENCES discovery_scan(id),
    actor uuid NOT NULL REFERENCES access_principal(id),
    request_key varchar(128) NOT NULL,
    request_hash char(64) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE(actor, request_key)
);

-- The item UUID is also the initial indexing request ID. Retain the receipt even
-- after a catalog deletion. Never retry by recreating a deleted service.
CREATE TABLE discovery_import_item (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    import_id uuid NOT NULL REFERENCES discovery_import(id) ON DELETE CASCADE,
    project_id bigint NOT NULL,
    name varchar(255) NOT NULL,
    state text NOT NULL DEFAULT 'PENDING' CHECK (state IN ('PENDING','REGISTERED','QUEUED','FAILED')),
    service_id uuid,
    job_id uuid,
    error_code text,
    lease uuid,
    lease_until timestamptz,
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE(import_id, project_id),
    CHECK ((state='QUEUED') = (job_id IS NOT NULL)),
    CHECK (state NOT IN ('QUEUED','REGISTERED') OR service_id IS NOT NULL)
);
CREATE INDEX idx_import_ready ON discovery_import_item(updated_at)
    WHERE state IN ('PENDING','REGISTERED');

CREATE TABLE branch_head_check (
    service_id uuid PRIMARY KEY REFERENCES registered_service(id) ON DELETE CASCADE,
    due_at timestamptz NOT NULL,
    checked_at timestamptz,
    error_code text
);
CREATE INDEX idx_head_check_due ON branch_head_check(due_at);
