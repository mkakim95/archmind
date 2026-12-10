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
