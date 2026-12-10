CREATE TABLE registered_service (
    id UUID PRIMARY KEY,
    stable_key VARCHAR(200) NOT NULL,
    display_name VARCHAR(255) NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_registered_service_stable_key UNIQUE (stable_key),
    CONSTRAINT ck_registered_service_stable_key_not_blank
        CHECK (btrim(stable_key) <> ''),
    CONSTRAINT ck_registered_service_display_name_not_blank
        CHECK (btrim(display_name) <> ''),
    CONSTRAINT ck_registered_service_status
        CHECK (status IN ('ACTIVE', 'DISABLED'))
);

CREATE TABLE source_repository (
    id UUID PRIMARY KEY,
    service_id UUID NOT NULL,
    stable_key VARCHAR(240) NOT NULL,
    display_name VARCHAR(255) NOT NULL,
    provider VARCHAR(32) NOT NULL,
    remote_uri TEXT NOT NULL,
    default_branch VARCHAR(255),
    status VARCHAR(24) NOT NULL DEFAULT 'REGISTERED',
    metadata JSONB NOT NULL DEFAULT '{}'::JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_source_repository_service
        FOREIGN KEY (service_id)
        REFERENCES registered_service (id)
        ON DELETE CASCADE,
    CONSTRAINT uq_source_repository_service_stable_key
        UNIQUE (service_id, stable_key),
    CONSTRAINT uq_source_repository_id_service
        UNIQUE (id, service_id),
    CONSTRAINT ck_source_repository_stable_key_not_blank
        CHECK (btrim(stable_key) <> ''),
    CONSTRAINT ck_source_repository_display_name_not_blank
        CHECK (btrim(display_name) <> ''),
    CONSTRAINT ck_source_repository_provider
        CHECK (provider IN ('GITLAB', 'GITHUB')),
    CONSTRAINT ck_source_repository_remote_uri_not_blank
        CHECK (btrim(remote_uri) <> ''),
    CONSTRAINT ck_source_repository_default_branch_not_blank
        CHECK (default_branch IS NULL OR btrim(default_branch) <> ''),
    CONSTRAINT ck_source_repository_status
        CHECK (status IN ('REGISTERED', 'INDEXING', 'READY', 'FAILED', 'DISABLED')),
    CONSTRAINT ck_source_repository_metadata_object
        CHECK (jsonb_typeof(metadata) = 'object')
);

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

CREATE INDEX idx_source_repository_service_status
    ON source_repository (service_id, status);

CREATE INDEX idx_repository_branch_repository_status
    ON repository_branch (repository_id, status, name);
