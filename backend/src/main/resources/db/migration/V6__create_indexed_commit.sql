CREATE TABLE indexed_commit (
    id UUID PRIMARY KEY,
    service_id UUID NOT NULL,
    repository_id UUID NOT NULL,
    branch_id UUID NOT NULL,
    commit_id UUID NOT NULL,
    commit_sha VARCHAR(64) NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'PENDING',
    attempt_count INTEGER NOT NULL DEFAULT 0,
    started_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,
    last_error TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_indexed_commit_repository
        FOREIGN KEY (repository_id, service_id)
        REFERENCES source_repository (id, service_id)
        ON DELETE CASCADE,
    CONSTRAINT fk_indexed_commit_branch
        FOREIGN KEY (branch_id, repository_id)
        REFERENCES repository_branch (id, repository_id)
        ON DELETE CASCADE,
    CONSTRAINT fk_indexed_commit_commit
        FOREIGN KEY (commit_id, repository_id, commit_sha)
        REFERENCES repository_commit (id, repository_id, commit_sha)
        ON DELETE CASCADE,
    CONSTRAINT uq_indexed_commit_repository_branch_commit
        UNIQUE (repository_id, branch_id, commit_id),
    CONSTRAINT uq_indexed_commit_identity
        UNIQUE (id, service_id, repository_id, commit_sha),
    CONSTRAINT ck_indexed_commit_sha
        CHECK (commit_sha ~ '^[0-9a-f]{40}([0-9a-f]{24})?$'),
    CONSTRAINT ck_indexed_commit_status
        CHECK (
            status IN (
                'PENDING', 'RUNNING', 'EMBEDDING_PENDING',
                'SUCCEEDED', 'FAILED', 'RETIRED'
            )
        ),
    CONSTRAINT ck_indexed_commit_attempt_count
        CHECK (attempt_count >= 0),
    CONSTRAINT ck_indexed_commit_started_at
        CHECK (status <> 'RUNNING' OR started_at IS NOT NULL),
    CONSTRAINT ck_indexed_commit_completed_at
        CHECK (status NOT IN ('SUCCEEDED', 'FAILED', 'RETIRED') OR completed_at IS NOT NULL),
    CONSTRAINT ck_indexed_commit_last_error
        CHECK (status <> 'FAILED' OR (last_error IS NOT NULL AND btrim(last_error) <> ''))
);

CREATE INDEX idx_indexed_commit_branch_status
    ON indexed_commit (branch_id, status);

CREATE INDEX idx_indexed_commit_commit
    ON indexed_commit (commit_id);

CREATE INDEX idx_indexed_commit_status
    ON indexed_commit (status, updated_at)
    WHERE status IN ('PENDING', 'RUNNING', 'FAILED');
