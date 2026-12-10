CREATE EXTENSION IF NOT EXISTS vector;

CREATE DOMAIN source_provider AS VARCHAR(32)
    CONSTRAINT ck_source_provider
        CHECK (VALUE IN ('GITLAB', 'GITHUB', 'GITEA'));

COMMENT ON DOMAIN source_provider IS
    'Repository provider adapter identifier. A new provider adapter extends this single check.';

CREATE DOMAIN git_commit_sha AS VARCHAR(64)
    CONSTRAINT ck_git_commit_sha
        CHECK (VALUE ~ '^[0-9a-f]{40}([0-9a-f]{24})?$');

COMMENT ON DOMAIN git_commit_sha IS
    'Full lowercase Git object id: SHA-1 (40 hex digits) or SHA-256 (64 hex digits).';
