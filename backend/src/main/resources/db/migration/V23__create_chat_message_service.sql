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

CREATE INDEX idx_chat_message_service_service
    ON chat_message_service (service_id, message_id);
