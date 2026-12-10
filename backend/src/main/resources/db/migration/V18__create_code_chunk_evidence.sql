CREATE TABLE code_chunk_evidence (
    service_id UUID NOT NULL,
    chunk_id UUID NOT NULL,
    evidence_id UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_code_chunk_evidence
        PRIMARY KEY (chunk_id, evidence_id),
    CONSTRAINT fk_code_chunk_evidence_chunk
        FOREIGN KEY (chunk_id, service_id)
        REFERENCES code_chunk (id, service_id)
        ON DELETE CASCADE,
    CONSTRAINT fk_code_chunk_evidence_evidence
        FOREIGN KEY (evidence_id, service_id)
        REFERENCES evidence (id, service_id)
        ON DELETE CASCADE
);

CREATE INDEX idx_code_chunk_evidence_evidence
    ON code_chunk_evidence (evidence_id);
