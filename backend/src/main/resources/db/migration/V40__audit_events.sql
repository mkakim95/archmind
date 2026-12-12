CREATE TABLE audit_event (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    occurred_at timestamptz NOT NULL DEFAULT now(),
    principal_id uuid,
    action text NOT NULL,
    resource_id uuid,
    allowed boolean NOT NULL
);
