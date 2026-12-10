CREATE TABLE chat_message (
    id UUID PRIMARY KEY,
    session_id UUID NOT NULL,
    sequence_no BIGINT NOT NULL,
    reply_to UUID,
    role VARCHAR(24) NOT NULL,
    content TEXT NOT NULL,
    response_mode VARCHAR(16),
    delivery_status VARCHAR(32) NOT NULL,
    projection_availability VARCHAR(32),
    path_availability VARCHAR(32),
    answer_details JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_chat_message_session
        FOREIGN KEY (session_id)
        REFERENCES chat_session (id)
        ON DELETE CASCADE,
    CONSTRAINT fk_chat_message_reply_to
        FOREIGN KEY (reply_to)
        REFERENCES chat_message (id)
        ON DELETE CASCADE,
    CONSTRAINT uq_chat_message_session_sequence
        UNIQUE (session_id, sequence_no),
    CONSTRAINT uq_chat_message_reply_to
        UNIQUE (reply_to),
    CONSTRAINT ck_chat_message_sequence
        CHECK (sequence_no >= 0),
    CONSTRAINT ck_chat_message_role
        CHECK (role IN ('USER', 'ASSISTANT')),
    CONSTRAINT ck_chat_message_content_not_blank
        CHECK (btrim(content) <> ''),
    CONSTRAINT ck_chat_message_response_mode
        CHECK (response_mode IS NULL OR response_mode IN ('DIRECT', 'LLM')),
    CONSTRAINT ck_chat_message_delivery_status
        CHECK (delivery_status IN ('USER', 'ANSWERED', 'INSUFFICIENT_DATA')),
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
        ),
    CONSTRAINT ck_chat_message_answer_details_object
        CHECK (answer_details IS NULL OR jsonb_typeof(answer_details) = 'object')
);

COMMENT ON COLUMN chat_message.reply_to IS
    'User question an assistant message answers; each question has at most one answer.';

COMMENT ON COLUMN chat_message.projection_availability IS
    'Readiness of the architecture projection used for this assistant response.';

COMMENT ON COLUMN chat_message.path_availability IS
    'Availability outcome of a requested verified architecture path.';
