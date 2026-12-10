CREATE TABLE service_resource_interaction (
    id UUID PRIMARY KEY,
    service_id UUID NOT NULL,
    indexed_commit_id UUID NOT NULL,
    resource_id UUID NOT NULL,
    interaction_type VARCHAR(120) NOT NULL,
    status VARCHAR(24) NOT NULL,
    confidence NUMERIC(5, 4) NOT NULL,
    stable_key VARCHAR(1000) NOT NULL,
    generation BIGINT NOT NULL,
    resolver_name VARCHAR(160) NOT NULL,
    resolver_version VARCHAR(120) NOT NULL,
    required_evidence_roles TEXT[] NOT NULL,
    attributes JSONB NOT NULL DEFAULT '{}'::JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_service_resource_interaction_service
        FOREIGN KEY (service_id) REFERENCES registered_service (id) ON DELETE CASCADE,
    CONSTRAINT fk_service_resource_interaction_commit
        FOREIGN KEY (indexed_commit_id) REFERENCES indexed_commit (id) ON DELETE CASCADE,
    CONSTRAINT fk_service_resource_interaction_resource
        FOREIGN KEY (resource_id) REFERENCES canonical_architecture_resource (id) ON DELETE RESTRICT,
    CONSTRAINT uq_service_resource_interaction_stable_key UNIQUE (service_id, stable_key),
    CONSTRAINT ck_service_resource_interaction_type CHECK (btrim(interaction_type) <> ''),
    CONSTRAINT ck_service_resource_interaction_status
        CHECK (status IN ('CONFIRMED', 'PROBABLE', 'UNRESOLVED')),
    CONSTRAINT ck_service_resource_interaction_confidence
        CHECK (confidence >= 0.0000 AND confidence <= 1.0000),
    CONSTRAINT ck_service_resource_interaction_stable_key CHECK (btrim(stable_key) <> ''),
    CONSTRAINT ck_service_resource_interaction_generation CHECK (generation > 0),
    CONSTRAINT ck_service_resource_interaction_resolver_name CHECK (btrim(resolver_name) <> ''),
    CONSTRAINT ck_service_resource_interaction_resolver_version CHECK (btrim(resolver_version) <> ''),
    CONSTRAINT ck_service_resource_interaction_required_roles
        CHECK (cardinality(required_evidence_roles) > 0),
    CONSTRAINT ck_service_resource_interaction_attributes CHECK (jsonb_typeof(attributes) = 'object')
);

CREATE INDEX idx_service_resource_interaction_service_status
    ON service_resource_interaction (service_id, status);

CREATE INDEX idx_service_resource_interaction_commit
    ON service_resource_interaction (indexed_commit_id);

CREATE INDEX idx_service_resource_interaction_resource
    ON service_resource_interaction (resource_id, interaction_type);

COMMENT ON COLUMN service_resource_interaction.generation IS
    'Generation of the last material content publication; it can lag the completed frontier when content is unchanged.';
