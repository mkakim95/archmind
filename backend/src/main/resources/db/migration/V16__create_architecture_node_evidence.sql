CREATE TABLE architecture_node_evidence (
    service_id UUID NOT NULL,
    node_id UUID NOT NULL,
    evidence_id UUID NOT NULL,
    observed_attributes JSONB NOT NULL DEFAULT '{}'::JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_architecture_node_evidence
        PRIMARY KEY (node_id, evidence_id),
    CONSTRAINT fk_architecture_node_evidence_node
        FOREIGN KEY (node_id, service_id)
        REFERENCES architecture_node (id, service_id)
        ON DELETE CASCADE,
    CONSTRAINT fk_architecture_node_evidence_evidence
        FOREIGN KEY (evidence_id, service_id)
        REFERENCES evidence (id, service_id)
        ON DELETE CASCADE,
    CONSTRAINT ck_architecture_node_evidence_observed_attributes_object
        CHECK (jsonb_typeof(observed_attributes) = 'object')
);

CREATE INDEX idx_architecture_node_evidence_evidence
    ON architecture_node_evidence (evidence_id);

COMMENT ON COLUMN architecture_node_evidence.observed_attributes IS
    'Analyzer attributes exactly as observed by this evidence source; active views choose only non-retired observations.';
