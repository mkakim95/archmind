CREATE TABLE repository_commit (
    id UUID PRIMARY KEY,
    repository_id UUID NOT NULL,
    commit_sha VARCHAR(64) NOT NULL,
    authored_at TIMESTAMPTZ,
    committed_at TIMESTAMPTZ,
    metadata JSONB NOT NULL DEFAULT '{}'::JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_repository_commit_repository
        FOREIGN KEY (repository_id)
        REFERENCES source_repository (id)
        ON DELETE CASCADE,
    CONSTRAINT uq_repository_commit_repository_sha
        UNIQUE (repository_id, commit_sha),
    CONSTRAINT uq_repository_commit_id_repository
        UNIQUE (id, repository_id),
    CONSTRAINT uq_repository_commit_id_repository_sha
        UNIQUE (id, repository_id, commit_sha),
    CONSTRAINT ck_repository_commit_sha
        CHECK (commit_sha ~ '^[0-9a-f]{40}([0-9a-f]{24})?$'),
    CONSTRAINT ck_repository_commit_metadata_object
        CHECK (jsonb_typeof(metadata) = 'object')
);
