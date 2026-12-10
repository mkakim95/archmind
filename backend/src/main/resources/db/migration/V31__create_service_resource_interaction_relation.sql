CREATE TABLE service_resource_interaction_relation (
    interaction_id UUID NOT NULL,
    relation_id UUID NOT NULL,
    support_role VARCHAR(120) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_service_resource_interaction_relation
        PRIMARY KEY (interaction_id, relation_id, support_role),
    CONSTRAINT fk_service_resource_interaction_relation_interaction
        FOREIGN KEY (interaction_id) REFERENCES service_resource_interaction (id) ON DELETE CASCADE,
    CONSTRAINT fk_service_resource_interaction_relation_relation
        FOREIGN KEY (relation_id) REFERENCES architecture_relation (id) ON DELETE CASCADE,
    CONSTRAINT ck_service_resource_interaction_relation_role CHECK (btrim(support_role) <> '')
);
