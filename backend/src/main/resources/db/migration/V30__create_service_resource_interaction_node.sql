CREATE TABLE service_resource_interaction_node (
    interaction_id UUID NOT NULL,
    node_id UUID NOT NULL,
    support_role VARCHAR(120) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_service_resource_interaction_node
        PRIMARY KEY (interaction_id, node_id, support_role),
    CONSTRAINT fk_service_resource_interaction_node_interaction
        FOREIGN KEY (interaction_id) REFERENCES service_resource_interaction (id) ON DELETE CASCADE,
    CONSTRAINT fk_service_resource_interaction_node_node
        FOREIGN KEY (node_id) REFERENCES architecture_node (id) ON DELETE CASCADE,
    CONSTRAINT ck_service_resource_interaction_node_role CHECK (btrim(support_role) <> '')
);
