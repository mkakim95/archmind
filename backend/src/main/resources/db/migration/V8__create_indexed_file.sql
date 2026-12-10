CREATE TABLE indexed_file (
    id UUID PRIMARY KEY,
    indexed_commit_id UUID NOT NULL,
    service_id UUID NOT NULL,
    repository_id UUID NOT NULL,
    commit_sha VARCHAR(64) NOT NULL,
    path TEXT NOT NULL,
    content_hash VARCHAR(64) NOT NULL,
    language VARCHAR(80),
    byte_size BIGINT,
    status VARCHAR(24) NOT NULL DEFAULT 'DISCOVERED',
    parser_version VARCHAR(120),
    technology_signals JSONB,
    indexed_at TIMESTAMPTZ,
    retired_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_indexed_file_indexed_commit
        FOREIGN KEY (indexed_commit_id, service_id, repository_id, commit_sha)
        REFERENCES indexed_commit (id, service_id, repository_id, commit_sha)
        ON DELETE CASCADE,
    CONSTRAINT uq_indexed_file_commit_path
        UNIQUE (indexed_commit_id, path),
    CONSTRAINT uq_indexed_file_id_service
        UNIQUE (id, service_id),
    CONSTRAINT uq_indexed_file_provenance
        UNIQUE (id, service_id, repository_id, commit_sha, path),
    CONSTRAINT ck_indexed_file_sha
        CHECK (commit_sha ~ '^[0-9a-f]{40}([0-9a-f]{24})?$'),
    CONSTRAINT ck_indexed_file_path
        CHECK (
            btrim(path) <> ''
            AND octet_length(path) <= 2000
            AND path !~ '^/'
            AND path !~ '(^|/)\.\.(/|$)'
        ),
    CONSTRAINT ck_indexed_file_content_hash
        CHECK (content_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ck_indexed_file_language_not_blank
        CHECK (language IS NULL OR btrim(language) <> ''),
    CONSTRAINT ck_indexed_file_byte_size
        CHECK (byte_size IS NULL OR byte_size >= 0),
    CONSTRAINT ck_indexed_file_status
        CHECK (status IN ('DISCOVERED', 'INDEXING', 'INDEXED', 'FAILED', 'RETIRED')),
    CONSTRAINT ck_indexed_file_parser_version_not_blank
        CHECK (parser_version IS NULL OR btrim(parser_version) <> ''),
    CONSTRAINT ck_indexed_file_technology_signals_array
        CHECK (
            technology_signals IS NULL
            OR jsonb_typeof(technology_signals) = 'array'
        ),
    CONSTRAINT ck_indexed_file_indexed_at
        CHECK (status <> 'INDEXED' OR indexed_at IS NOT NULL),
    CONSTRAINT ck_indexed_file_retirement
        CHECK ((status = 'RETIRED') = (retired_at IS NOT NULL))
);

COMMENT ON COLUMN indexed_file.technology_signals IS
    'Repository technology signals emitted while indexing this immutable file snapshot.';

CREATE INDEX idx_indexed_file_provenance_lookup
    ON indexed_file (repository_id, commit_sha, path);

CREATE INDEX idx_indexed_file_path
    ON indexed_file (repository_id, path);

CREATE INDEX idx_indexed_file_actionable_status
    ON indexed_file (status, updated_at)
    WHERE status IN ('DISCOVERED', 'INDEXING', 'FAILED');

CREATE UNIQUE INDEX uq_indexed_file_active_repository_path
    ON indexed_file (repository_id, path)
    WHERE retired_at IS NULL;
