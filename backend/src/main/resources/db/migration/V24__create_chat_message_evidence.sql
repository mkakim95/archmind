CREATE TABLE chat_message_evidence (
    message_id UUID NOT NULL,
    evidence_id UUID NOT NULL,
    citation_rank INTEGER NOT NULL,
    relevance NUMERIC(5, 4),
    excerpt TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_chat_message_evidence
        PRIMARY KEY (message_id, evidence_id),
    CONSTRAINT fk_chat_message_evidence_message
        FOREIGN KEY (message_id)
        REFERENCES chat_message (id)
        ON DELETE CASCADE,
    CONSTRAINT fk_chat_message_evidence_evidence
        FOREIGN KEY (evidence_id)
        REFERENCES evidence (id)
        ON DELETE CASCADE,
    CONSTRAINT uq_chat_message_evidence_rank
        UNIQUE (message_id, citation_rank),
    CONSTRAINT ck_chat_message_evidence_rank
        CHECK (citation_rank >= 1),
    CONSTRAINT ck_chat_message_evidence_relevance
        CHECK (relevance IS NULL OR (relevance >= 0.0000 AND relevance <= 1.0000)),
    CONSTRAINT ck_chat_message_evidence_excerpt_not_blank
        CHECK (excerpt IS NULL OR btrim(excerpt) <> '')
);

CREATE INDEX idx_chat_message_evidence_evidence
    ON chat_message_evidence (evidence_id);
