CREATE TABLE service_resource_interaction_evidence (
    interaction_id UUID NOT NULL,
    evidence_id UUID NOT NULL,
    support_role VARCHAR(120) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_service_resource_interaction_evidence
        PRIMARY KEY (interaction_id, evidence_id, support_role),
    CONSTRAINT fk_service_resource_interaction_evidence_interaction
        FOREIGN KEY (interaction_id) REFERENCES service_resource_interaction (id) ON DELETE CASCADE,
    CONSTRAINT fk_service_resource_interaction_evidence_evidence
        FOREIGN KEY (evidence_id) REFERENCES evidence (id) ON DELETE CASCADE,
    CONSTRAINT ck_service_resource_interaction_evidence_role CHECK (btrim(support_role) <> '')
);

CREATE INDEX idx_service_resource_interaction_evidence_role
    ON service_resource_interaction_evidence (interaction_id, support_role, evidence_id);

CREATE INDEX idx_service_resource_interaction_evidence_evidence
    ON service_resource_interaction_evidence (evidence_id);
