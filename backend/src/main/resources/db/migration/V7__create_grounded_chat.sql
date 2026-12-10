-- Grounded chat depends on the architecture evidence model created in V5.
CREATE TABLE chat_session (
    id UUID PRIMARY KEY,
    service_id UUID NOT NULL,
    title VARCHAR(500),
    status VARCHAR(24) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_chat_session_service
        FOREIGN KEY (service_id)
        REFERENCES registered_service (id)
        ON DELETE CASCADE,
    CONSTRAINT ck_chat_session_title_not_blank
        CHECK (title IS NULL OR btrim(title) <> ''),
    CONSTRAINT ck_chat_session_status
        CHECK (status IN ('ACTIVE', 'ARCHIVED'))
);

CREATE TABLE chat_session_service (
    session_id UUID NOT NULL,
    service_id UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_chat_session_service
        PRIMARY KEY (session_id, service_id),
    CONSTRAINT fk_chat_session_service_session
        FOREIGN KEY (session_id)
        REFERENCES chat_session (id)
        ON DELETE CASCADE,
    CONSTRAINT fk_chat_session_service_service
        FOREIGN KEY (service_id)
        REFERENCES registered_service (id)
        ON DELETE CASCADE
);

CREATE TABLE chat_message (
    id UUID PRIMARY KEY,
    session_id UUID NOT NULL,
    sequence_no BIGINT NOT NULL,
    role VARCHAR(24) NOT NULL,
    content TEXT NOT NULL,
    response_mode VARCHAR(16),
    delivery_status VARCHAR(32) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_chat_message_session
        FOREIGN KEY (session_id)
        REFERENCES chat_session (id)
        ON DELETE CASCADE,
    CONSTRAINT uq_chat_message_session_sequence
        UNIQUE (session_id, sequence_no),
    CONSTRAINT ck_chat_message_sequence
        CHECK (sequence_no >= 0),
    CONSTRAINT ck_chat_message_role
        CHECK (role IN ('USER', 'ASSISTANT', 'SYSTEM')),
    CONSTRAINT ck_chat_message_content_not_blank
        CHECK (btrim(content) <> ''),
    CONSTRAINT ck_chat_message_response_mode
        CHECK (response_mode IS NULL OR response_mode IN ('DIRECT', 'LLM')),
    CONSTRAINT ck_chat_message_delivery_status
        CHECK (
            delivery_status IN (
                'USER', 'SYSTEM', 'ANSWERED', 'INSUFFICIENT_DATA'
            )
        ),
    CONSTRAINT ck_chat_message_response_contract
        CHECK (
            (
                role = 'ASSISTANT'
                AND response_mode IS NOT NULL
                AND delivery_status IN ('ANSWERED', 'INSUFFICIENT_DATA')
            )
            OR (
                role = 'USER'
                AND response_mode IS NULL
                AND delivery_status = 'USER'
            )
            OR (
                role = 'SYSTEM'
                AND response_mode IS NULL
                AND delivery_status = 'SYSTEM'
            )
        )
);

CREATE TABLE chat_message_service (
    message_id UUID NOT NULL,
    service_id UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_chat_message_service
        PRIMARY KEY (message_id, service_id),
    CONSTRAINT fk_chat_message_service_message
        FOREIGN KEY (message_id)
        REFERENCES chat_message (id)
        ON DELETE CASCADE,
    CONSTRAINT fk_chat_message_service_service
        FOREIGN KEY (service_id)
        REFERENCES registered_service (id)
        ON DELETE CASCADE
);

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

CREATE INDEX idx_chat_session_service_status
    ON chat_session (service_id, status);

CREATE INDEX idx_chat_session_service_service
    ON chat_session_service (service_id, session_id);

CREATE INDEX idx_chat_message_service_service
    ON chat_message_service (service_id, message_id);

CREATE INDEX idx_chat_message_evidence_evidence
    ON chat_message_evidence (evidence_id);
