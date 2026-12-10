CREATE TABLE chat_session (
    id UUID PRIMARY KEY,
    title VARCHAR(500),
    status VARCHAR(24) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_chat_session_title_not_blank
        CHECK (title IS NULL OR btrim(title) <> ''),
    CONSTRAINT ck_chat_session_status
        CHECK (status IN ('ACTIVE', 'ARCHIVED'))
);

COMMENT ON TABLE chat_session IS
    'Conversation container. The services a session covers are listed in chat_session_service.';

CREATE INDEX idx_chat_session_recent
    ON chat_session (updated_at DESC, id);
