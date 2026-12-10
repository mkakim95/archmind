CREATE TABLE canonical_architecture_resource (
    id UUID PRIMARY KEY,
    resource_kind VARCHAR(120) NOT NULL,
    namespace_key VARCHAR(256) NOT NULL,
    canonical_key VARCHAR(1000) NOT NULL,
    display_name VARCHAR(500) NOT NULL,
    attributes JSONB NOT NULL DEFAULT '{}'::JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_canonical_architecture_resource_identity
        UNIQUE (resource_kind, namespace_key, canonical_key),
    CONSTRAINT ck_canonical_architecture_resource_kind CHECK (btrim(resource_kind) <> ''),
    CONSTRAINT ck_canonical_architecture_resource_namespace CHECK (btrim(namespace_key) <> ''),
    CONSTRAINT ck_canonical_architecture_resource_key CHECK (btrim(canonical_key) <> ''),
    CONSTRAINT ck_canonical_architecture_resource_display_name CHECK (btrim(display_name) <> ''),
    CONSTRAINT ck_canonical_architecture_resource_attributes
        CHECK (jsonb_typeof(attributes) = 'object')
);

COMMENT ON TABLE canonical_architecture_resource IS
    'Repository-agnostic resources shared by service interactions. Resource kinds are open values supplied by capability adapters.';
