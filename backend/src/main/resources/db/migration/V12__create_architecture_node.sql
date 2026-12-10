CREATE TABLE architecture_node (
    id UUID PRIMARY KEY,
    service_id UUID NOT NULL,
    node_type VARCHAR(40) NOT NULL,
    stable_key VARCHAR(500) NOT NULL,
    display_name VARCHAR(500) NOT NULL,
    attributes JSONB NOT NULL DEFAULT '{}'::JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_architecture_node_service
        FOREIGN KEY (service_id)
        REFERENCES registered_service (id)
        ON DELETE CASCADE,
    CONSTRAINT uq_architecture_node_stable_key
        UNIQUE (service_id, node_type, stable_key),
    CONSTRAINT uq_architecture_node_id_service
        UNIQUE (id, service_id),
    CONSTRAINT ck_architecture_node_type
        CHECK (
            node_type IN (
                'SERVICE',
                'API_ENDPOINT',
                'KAFKA_TOPIC',
                'KAFKA_EVENT',
                'DATABASE',
                'DATABASE_TABLE',
                'CODE_SYMBOL'
            )
        ),
    CONSTRAINT ck_architecture_node_stable_key_not_blank
        CHECK (btrim(stable_key) <> ''),
    CONSTRAINT ck_architecture_node_display_name_not_blank
        CHECK (btrim(display_name) <> ''),
    CONSTRAINT ck_architecture_node_attributes_object
        CHECK (jsonb_typeof(attributes) = 'object')
);

CREATE INDEX idx_architecture_node_service_type
    ON architecture_node (service_id, node_type);

CREATE INDEX idx_architecture_node_api_identifier
    ON architecture_node (
        service_id,
        (attributes ->> 'httpMethod'),
        (attributes ->> 'path')
    )
    WHERE node_type = 'API_ENDPOINT';

CREATE INDEX idx_architecture_node_topic_identifier
    ON architecture_node (
        service_id,
        (attributes ->> 'topic')
    )
    WHERE node_type IN ('KAFKA_TOPIC', 'KAFKA_EVENT');

CREATE INDEX idx_architecture_node_table_identifier
    ON architecture_node (
        service_id,
        (attributes ->> 'database'),
        (attributes ->> 'schema'),
        (attributes ->> 'table')
    )
    WHERE node_type = 'DATABASE_TABLE';
