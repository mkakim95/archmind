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

CREATE INDEX idx_chat_session_service_status
    ON chat_session (service_id, status);

CREATE INDEX idx_chat_session_recent ON chat_session(updated_at DESC, id);
