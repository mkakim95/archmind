CREATE TABLE architecture_relation (
    id UUID PRIMARY KEY,
    service_id UUID NOT NULL,
    source_node_id UUID NOT NULL,
    target_node_id UUID NOT NULL,
    relation_type VARCHAR(40) NOT NULL,
    stable_key VARCHAR(500) NOT NULL,
    attributes JSONB NOT NULL DEFAULT '{}'::JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_architecture_relation_service
        FOREIGN KEY (service_id)
        REFERENCES registered_service (id)
        ON DELETE CASCADE,
    CONSTRAINT fk_architecture_relation_source
        FOREIGN KEY (source_node_id, service_id)
        REFERENCES architecture_node (id, service_id)
        ON DELETE CASCADE,
    CONSTRAINT fk_architecture_relation_target
        FOREIGN KEY (target_node_id)
        REFERENCES architecture_node (id)
        ON DELETE CASCADE,
    CONSTRAINT uq_architecture_relation_stable_key
        UNIQUE (service_id, relation_type, stable_key),
    CONSTRAINT uq_architecture_relation_edge
        UNIQUE (service_id, source_node_id, target_node_id, relation_type),
    CONSTRAINT uq_architecture_relation_id_service
        UNIQUE (id, service_id),
    CONSTRAINT ck_architecture_relation_type
        CHECK (
            relation_type IN (
                'CALLS_HTTP',
                'PRODUCES_EVENT',
                'CONSUMES_EVENT',
                'READS_TABLE',
                'WRITES_TABLE',
                'REFERENCES_TABLE',
                'EXPOSES_API'
            )
        ),
    CONSTRAINT ck_architecture_relation_stable_key_not_blank
        CHECK (btrim(stable_key) <> ''),
    CONSTRAINT ck_architecture_relation_attributes_object
        CHECK (jsonb_typeof(attributes) = 'object')
);

CREATE INDEX idx_architecture_relation_service_type
    ON architecture_relation (service_id, relation_type);

CREATE INDEX idx_architecture_relation_source_type
    ON architecture_relation (source_node_id, relation_type);

CREATE INDEX idx_architecture_relation_target_type
    ON architecture_relation (target_node_id, relation_type);
