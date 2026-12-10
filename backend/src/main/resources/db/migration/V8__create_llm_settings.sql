CREATE TABLE llm_settings (
    singleton_id SMALLINT PRIMARY KEY DEFAULT 1,
    provider_id VARCHAR(96) NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT FALSE,
    values_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    encrypted_secrets TEXT,
    secret_keys_json JSONB NOT NULL DEFAULT '[]'::jsonb,
    version BIGINT NOT NULL DEFAULT 1,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_llm_settings_singleton CHECK (singleton_id = 1),
    CONSTRAINT ck_llm_settings_provider_not_blank CHECK (btrim(provider_id) <> ''),
    CONSTRAINT ck_llm_settings_values_object CHECK (jsonb_typeof(values_json) = 'object'),
    CONSTRAINT ck_llm_settings_secret_keys_array CHECK (jsonb_typeof(secret_keys_json) = 'array'),
    CONSTRAINT ck_llm_settings_encrypted_secret_not_blank
        CHECK (encrypted_secrets IS NULL OR btrim(encrypted_secrets) <> ''),
    CONSTRAINT ck_llm_settings_version_positive CHECK (version >= 1)
);

