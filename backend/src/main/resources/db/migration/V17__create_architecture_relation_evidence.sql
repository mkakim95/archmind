CREATE TABLE architecture_relation_evidence (
    service_id UUID NOT NULL,
    relation_id UUID NOT NULL,
    evidence_id UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_architecture_relation_evidence
        PRIMARY KEY (relation_id, evidence_id),
    CONSTRAINT fk_architecture_relation_evidence_relation
        FOREIGN KEY (relation_id, service_id)
        REFERENCES architecture_relation (id, service_id)
        ON DELETE CASCADE,
    CONSTRAINT fk_architecture_relation_evidence_evidence
        FOREIGN KEY (evidence_id, service_id)
        REFERENCES evidence (id, service_id)
        ON DELETE CASCADE
);

CREATE INDEX idx_architecture_relation_evidence_evidence
    ON architecture_relation_evidence (evidence_id);
