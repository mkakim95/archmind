CREATE TABLE indexing_job (
    id UUID PRIMARY KEY,
    indexed_commit_id UUID NOT NULL,
    job_type VARCHAR(32) NOT NULL,
    trigger_type VARCHAR(24) NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'ACCEPTED',
    idempotency_key VARCHAR(500) NOT NULL,
    provider VARCHAR(32) NOT NULL,
    provider_project_id BIGINT NOT NULL,
    repository_url TEXT NOT NULL,
    branch_name VARCHAR(255) NOT NULL,
    before_commit_sha VARCHAR(64),
    attempt_count INTEGER NOT NULL DEFAULT 0,
    claim_at TIMESTAMPTZ,
    heartbeat_at TIMESTAMPTZ,
    available_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    total_files INTEGER NOT NULL DEFAULT 0,
    processed_files INTEGER NOT NULL DEFAULT 0,
    skipped_files INTEGER NOT NULL DEFAULT 0,
    deleted_files INTEGER NOT NULL DEFAULT 0,
    failed_files INTEGER NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    started_at TIMESTAMPTZ,
    finished_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    last_error TEXT,
    failure_detail TEXT,
    excluded_files INTEGER NOT NULL DEFAULT 0,
    context_total_files INTEGER NOT NULL DEFAULT 0,
    context_read_files INTEGER NOT NULL DEFAULT 0,
    cancel_requested_at TIMESTAMPTZ,
    CONSTRAINT fk_indexing_job_indexed_commit
        FOREIGN KEY (indexed_commit_id)
        REFERENCES indexed_commit (id)
        ON DELETE CASCADE,
    CONSTRAINT uq_indexing_job_commit_type
        UNIQUE (indexed_commit_id, job_type),
    CONSTRAINT uq_indexing_job_idempotency
        UNIQUE (idempotency_key),
    CONSTRAINT ck_indexing_job_type
        CHECK (job_type IN ('FULL', 'INCREMENTAL')),
    CONSTRAINT ck_indexing_job_trigger_type
        CHECK (trigger_type IN ('WEBHOOK', 'MANUAL')),
    CONSTRAINT ck_indexing_job_project_id
        CHECK (provider_project_id > 0),
    CONSTRAINT ck_indexing_job_repository_url
        CHECK (btrim(repository_url) <> ''),
    CONSTRAINT ck_indexing_job_branch_name
        CHECK (btrim(branch_name) <> ''),
    CONSTRAINT ck_indexing_job_before_commit_sha
        CHECK (
            before_commit_sha IS NULL
            OR before_commit_sha ~ '^[0-9a-f]{40}([0-9a-f]{24})?$'
        ),
    CONSTRAINT ck_indexing_job_attempt_count
        CHECK (attempt_count >= 0),
    CONSTRAINT ck_indexing_job_claim
        CHECK (
            status <> 'RUNNING'
            OR (claim_at IS NOT NULL AND heartbeat_at IS NOT NULL)
        ),
    CONSTRAINT ck_indexing_job_counts
        CHECK (
            total_files >= 0
            AND processed_files >= 0
            AND skipped_files >= 0
            AND deleted_files >= 0
            AND failed_files >= 0
            AND processed_files + skipped_files + deleted_files + failed_files <= total_files
        ),
    CONSTRAINT ck_indexing_job_file_visibility
        CHECK (
            excluded_files >= 0
            AND context_total_files >= 0
            AND context_read_files >= 0
            AND context_read_files <= context_total_files
        ),
    CONSTRAINT ck_indexing_job_status
        CHECK (
            status IN (
                'ACCEPTED', 'RUNNING', 'EMBEDDING_PENDING',
                'COMPLETED', 'RETRYABLE', 'FAILED', 'SUPERSEDED', 'CANCELLED'
            )
        ),
    CONSTRAINT ck_indexing_job_finished
        CHECK (
            status NOT IN ('COMPLETED', 'FAILED', 'SUPERSEDED', 'CANCELLED')
            OR finished_at IS NOT NULL
        ),
    CONSTRAINT ck_indexing_job_failure
        CHECK (
            status NOT IN ('RETRYABLE', 'FAILED', 'SUPERSEDED', 'CANCELLED')
            OR (last_error IS NOT NULL AND btrim(last_error) <> '')
        ),
    CONSTRAINT ck_indexing_job_cancel_requested
        CHECK (cancel_requested_at IS NULL OR status <> 'ACCEPTED'),
    CONSTRAINT ck_indexing_job_provider
        CHECK (provider IN ('GITLAB', 'GITHUB', 'GITEA'))
);

CREATE INDEX idx_indexing_job_actionable_status
    ON indexing_job (available_at, created_at)
    WHERE status IN ('ACCEPTED', 'RETRYABLE');

CREATE INDEX idx_indexing_job_stale_lease
    ON indexing_job (heartbeat_at)
    WHERE status = 'RUNNING';

CREATE INDEX idx_indexing_job_recent_commit
    ON indexing_job (indexed_commit_id, created_at DESC);

CREATE INDEX idx_indexing_job_branch_order
    ON indexing_job (created_at, id)
    WHERE status IN ('ACCEPTED', 'RUNNING', 'EMBEDDING_PENDING', 'RETRYABLE');

COMMENT ON COLUMN indexing_job.cancel_requested_at IS
    'When an operator asked a running job to stop. The worker reads it at heartbeat time and ends '
    'the run as CANCELLED at the next file boundary.';
