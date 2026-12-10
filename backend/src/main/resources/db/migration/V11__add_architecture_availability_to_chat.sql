ALTER TABLE chat_message
    ADD COLUMN projection_availability VARCHAR(32),
    ADD COLUMN path_availability VARCHAR(32),
    ADD CONSTRAINT ck_chat_message_projection_availability
        CHECK (
            projection_availability IS NULL
            OR projection_availability IN (
                'READY', 'NOT_BUILT', 'REINDEX_REQUIRED', 'PENDING', 'FAILED'
            )
        ),
    ADD CONSTRAINT ck_chat_message_path_availability
        CHECK (
            path_availability IS NULL
            OR path_availability IN (
                'READY', 'NOT_BUILT', 'REINDEX_REQUIRED', 'PENDING', 'FAILED',
                'SELECTION_TOO_NARROW', 'NO_CONFIRMED_PATH'
            )
        );

COMMENT ON COLUMN chat_message.projection_availability IS
    'Readiness of the architecture projection used for this assistant response.';

COMMENT ON COLUMN chat_message.path_availability IS
    'Availability outcome of a requested verified architecture path.';
