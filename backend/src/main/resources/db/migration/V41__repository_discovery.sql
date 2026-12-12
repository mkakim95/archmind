CREATE TABLE discovery_subscription (
    id uuid PRIMARY KEY,
    provider source_provider NOT NULL,
    namespace varchar(255) NOT NULL CHECK (btrim(namespace) <> ''),
    target_group_id uuid REFERENCES service_group(id),
    actor uuid NOT NULL REFERENCES access_principal(id),
    enabled boolean NOT NULL DEFAULT true,
    interval_hours integer NOT NULL DEFAULT 6 CHECK (interval_hours BETWEEN 1 AND 8760),
    next_due_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (provider, namespace)
);

CREATE TABLE discovery_scan (
    id uuid PRIMARY KEY,
    subscription_id uuid NOT NULL REFERENCES discovery_subscription(id) ON DELETE CASCADE,
    actor uuid NOT NULL REFERENCES access_principal(id),
    sequence_no bigint GENERATED ALWAYS AS IDENTITY,
    state text NOT NULL CHECK (state IN ('QUEUED','RUNNING','RETRYABLE','COMPLETE','FAILED')),
    created_at timestamptz NOT NULL DEFAULT now(),
    finished_at timestamptz,
    cursor varchar(512),
    page_count integer NOT NULL DEFAULT 0,
    expected_total bigint,
    item_count bigint NOT NULL DEFAULT 0,
    lease uuid,
    lease_until timestamptz,
    retry_at timestamptz NOT NULL DEFAULT now(),
    failures integer NOT NULL DEFAULT 0,
    failure_code text
);

CREATE UNIQUE INDEX uq_discovery_scan_running ON discovery_scan(subscription_id)
WHERE state IN ('QUEUED','RUNNING','RETRYABLE');
CREATE INDEX idx_discovery_scan_history ON discovery_scan(subscription_id, sequence_no DESC);

-- A repeated continuation token invalidates the entire page, even after a restart.
CREATE TABLE discovery_cursor (
    scan_id uuid NOT NULL REFERENCES discovery_scan(id) ON DELETE CASCADE,
    cursor varchar(512) NOT NULL,
    PRIMARY KEY (scan_id, cursor)
);

CREATE TABLE discovery_entry (
    scan_id uuid NOT NULL REFERENCES discovery_scan(id) ON DELETE CASCADE,
    project_id bigint NOT NULL CHECK (project_id > 0),
    full_name text NOT NULL,
    repository_url text NOT NULL,
    default_branch text,
    archived boolean NOT NULL,
    empty boolean NOT NULL,
    fork boolean NOT NULL,
    decision text NOT NULL,
    reasons text[] NOT NULL DEFAULT '{}',
    PRIMARY KEY (scan_id, project_id)
);
