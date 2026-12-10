CREATE TABLE architecture_reconciliation_job (
    id UUID PRIMARY KEY,
    service_id UUID NOT NULL,
    indexed_commit_id UUID NOT NULL,
    generation BIGINT NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'PENDING',
    attempt_count INTEGER NOT NULL DEFAULT 0,
    available_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    claim_at TIMESTAMPTZ,
    heartbeat_at TIMESTAMPTZ,
    finished_at TIMESTAMPTZ,
    last_error TEXT,
    reason VARCHAR(160) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_architecture_reconciliation_job_service
        FOREIGN KEY (service_id) REFERENCES registered_service (id) ON DELETE CASCADE,
    CONSTRAINT fk_architecture_reconciliation_job_commit
        FOREIGN KEY (indexed_commit_id) REFERENCES indexed_commit (id) ON DELETE CASCADE,
    CONSTRAINT uq_architecture_reconciliation_job_generation UNIQUE (service_id, generation),
    CONSTRAINT ck_architecture_reconciliation_job_generation CHECK (generation > 0),
    CONSTRAINT ck_architecture_reconciliation_job_status
        CHECK (status IN ('PENDING', 'RUNNING', 'RETRY', 'COMPLETED', 'SUPERSEDED', 'FAILED')),
    CONSTRAINT ck_architecture_reconciliation_job_attempts CHECK (attempt_count >= 0),
    CONSTRAINT ck_architecture_reconciliation_job_claim
        CHECK (status <> 'RUNNING' OR (claim_at IS NOT NULL AND heartbeat_at IS NOT NULL)),
    CONSTRAINT ck_architecture_reconciliation_job_finished
        CHECK (status NOT IN ('COMPLETED', 'SUPERSEDED', 'FAILED') OR finished_at IS NOT NULL),
    CONSTRAINT ck_architecture_reconciliation_job_error
        CHECK (status NOT IN ('RETRY', 'FAILED', 'SUPERSEDED')
            OR (last_error IS NOT NULL AND btrim(last_error) <> '')),
    CONSTRAINT ck_architecture_reconciliation_job_reason CHECK (btrim(reason) <> '')
);

CREATE INDEX idx_architecture_reconciliation_job_claim
    ON architecture_reconciliation_job (available_at, created_at)
    WHERE status IN ('PENDING', 'RETRY');

CREATE INDEX idx_architecture_reconciliation_job_lease
    ON architecture_reconciliation_job (heartbeat_at)
    WHERE status = 'RUNNING';

CREATE INDEX idx_architecture_reconciliation_job_commit
    ON architecture_reconciliation_job (indexed_commit_id);
