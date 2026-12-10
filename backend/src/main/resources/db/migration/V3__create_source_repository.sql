CREATE TABLE source_repository (
    id UUID PRIMARY KEY,
    service_id UUID NOT NULL,
    stable_key VARCHAR(240) NOT NULL,
    display_name VARCHAR(255) NOT NULL,
    provider source_provider NOT NULL,
    remote_uri TEXT NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'REGISTERED',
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
    CONSTRAINT uq_source_repository_id_service_provider
        UNIQUE (id, service_id, provider),
    CONSTRAINT ck_source_repository_stable_key_not_blank
        CHECK (btrim(stable_key) <> ''),
    CONSTRAINT ck_source_repository_display_name_not_blank
        CHECK (btrim(display_name) <> ''),
    CONSTRAINT ck_source_repository_remote_uri_not_blank
        CHECK (btrim(remote_uri) <> ''),
    CONSTRAINT ck_source_repository_status
        CHECK (status IN ('REGISTERED', 'DISABLED'))
);

COMMENT ON COLUMN source_repository.status IS
    'DISABLED marks a repository replaced by a source change; its evidence stays citable.';
