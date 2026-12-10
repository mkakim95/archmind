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

CREATE INDEX idx_chat_session_service_service
    ON chat_session_service (service_id, session_id);
