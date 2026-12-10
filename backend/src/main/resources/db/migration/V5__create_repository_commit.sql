CREATE TABLE repository_commit (
    id UUID PRIMARY KEY,
    repository_id UUID NOT NULL,
    commit_sha git_commit_sha NOT NULL,
    authored_at TIMESTAMPTZ,
    committed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_repository_commit_repository
        FOREIGN KEY (repository_id)
        REFERENCES source_repository (id)
        ON DELETE CASCADE,
    CONSTRAINT uq_repository_commit_repository_sha
        UNIQUE (repository_id, commit_sha),
    CONSTRAINT uq_repository_commit_id_repository_sha
        UNIQUE (id, repository_id, commit_sha)
);
