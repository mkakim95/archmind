CREATE TABLE repository_branch (
    id UUID PRIMARY KEY,
    repository_id UUID NOT NULL,
    name VARCHAR(255) NOT NULL,
    head_commit_sha VARCHAR(64),
    status VARCHAR(24) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_repository_branch_repository
        FOREIGN KEY (repository_id)
        REFERENCES source_repository (id)
        ON DELETE CASCADE,
    CONSTRAINT uq_repository_branch_repository_name
        UNIQUE (repository_id, name),
    CONSTRAINT uq_repository_branch_id_repository
        UNIQUE (id, repository_id),
    CONSTRAINT ck_repository_branch_name_not_blank
        CHECK (btrim(name) <> ''),
    CONSTRAINT ck_repository_branch_head_commit_sha
        CHECK (
            head_commit_sha IS NULL
            OR head_commit_sha ~ '^[0-9a-f]{40}([0-9a-f]{24})?$'
        ),
    CONSTRAINT ck_repository_branch_status
        CHECK (status IN ('ACTIVE', 'RETIRED'))
);

CREATE INDEX idx_repository_branch_repository_status
    ON repository_branch (repository_id, status, name);
