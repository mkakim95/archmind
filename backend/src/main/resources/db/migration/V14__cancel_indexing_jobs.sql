-- A run that was started by mistake can only be waited out today: every terminal status a job can
-- reach describes something that happened to the work, not a decision to stop it. An operator
-- cancellation is neither a failure nor a supersession, so it gets its own terminal status, and a
-- request to stop a run already in progress is recorded as a flag the worker reads between files.
ALTER TABLE indexing_job
    ADD COLUMN cancel_requested_at TIMESTAMPTZ;

ALTER TABLE indexing_job
    DROP CONSTRAINT ck_indexing_job_status,
    DROP CONSTRAINT ck_indexing_job_finished,
    DROP CONSTRAINT ck_indexing_job_failure;

ALTER TABLE indexing_job
    ADD CONSTRAINT ck_indexing_job_status
        CHECK (
            status IN (
                'ACCEPTED', 'RUNNING', 'EMBEDDING_PENDING',
                'COMPLETED', 'RETRYABLE', 'FAILED', 'SUPERSEDED', 'CANCELLED'
            )
        ),
    ADD CONSTRAINT ck_indexing_job_finished
        CHECK (
            status NOT IN ('COMPLETED', 'FAILED', 'SUPERSEDED', 'CANCELLED')
            OR finished_at IS NOT NULL
        ),
    ADD CONSTRAINT ck_indexing_job_failure
        CHECK (
            status NOT IN ('RETRYABLE', 'FAILED', 'SUPERSEDED', 'CANCELLED')
            OR (last_error IS NOT NULL AND btrim(last_error) <> '')
        ),
    ADD CONSTRAINT ck_indexing_job_cancel_requested
        CHECK (cancel_requested_at IS NULL OR status <> 'ACCEPTED');

COMMENT ON COLUMN indexing_job.cancel_requested_at IS
    'When an operator asked a running job to stop. The worker reads it at heartbeat time and ends '
    'the run as CANCELLED at the next file boundary.';
