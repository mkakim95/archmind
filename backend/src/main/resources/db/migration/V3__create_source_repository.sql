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
    CONSTRAINT ck_source_repository_remote_uri_not_blank
        CHECK (btrim(remote_uri) <> ''),
    CONSTRAINT ck_source_repository_default_branch_not_blank
        CHECK (default_branch IS NULL OR btrim(default_branch) <> ''),
    CONSTRAINT ck_source_repository_status
        CHECK (status IN ('REGISTERED', 'INDEXING', 'READY', 'FAILED', 'DISABLED')),
    CONSTRAINT ck_source_repository_metadata_object
        CHECK (jsonb_typeof(metadata) = 'object'),
    CONSTRAINT ck_source_repository_provider
        CHECK (provider IN ('GITLAB', 'GITHUB', 'GITEA'))
);

CREATE INDEX idx_source_repository_service_status
    ON source_repository (service_id, status);
