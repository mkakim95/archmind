CREATE TABLE chat_message (
    id UUID PRIMARY KEY,
    session_id UUID NOT NULL,
    sequence_no BIGINT NOT NULL,
    role VARCHAR(24) NOT NULL,
    content TEXT NOT NULL,
    response_mode VARCHAR(16),
    delivery_status VARCHAR(32) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    projection_availability VARCHAR(32),
    path_availability VARCHAR(32),
    reply_to UUID REFERENCES chat_message(id) ON DELETE CASCADE,
    answer_details JSONB,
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
        ),
    CONSTRAINT ck_chat_message_projection_availability
        CHECK (
            projection_availability IS NULL
            OR projection_availability IN (
                'READY', 'NOT_BUILT', 'REINDEX_REQUIRED', 'PENDING', 'FAILED'
            )
        ),
    CONSTRAINT ck_chat_message_path_availability
        CHECK (
            path_availability IS NULL
            OR path_availability IN (
                'READY', 'NOT_BUILT', 'REINDEX_REQUIRED', 'PENDING', 'FAILED',
                'SELECTION_TOO_NARROW', 'NO_CONFIRMED_PATH'
            )
        )
);

COMMENT ON COLUMN chat_message.projection_availability IS
    'Readiness of the architecture projection used for this assistant response.';

COMMENT ON COLUMN chat_message.path_availability IS
    'Availability outcome of a requested verified architecture path.';

CREATE UNIQUE INDEX idx_chat_message_reply ON chat_message(reply_to) WHERE reply_to IS NOT NULL;
