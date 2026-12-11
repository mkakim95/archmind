ALTER TABLE architecture_node
    DROP CONSTRAINT ck_architecture_node_type,
    ADD CONSTRAINT ck_architecture_node_type CHECK (node_type IN (
        'SERVICE', 'API_ENDPOINT', 'KAFKA_TOPIC', 'KAFKA_EVENT',
        'DATABASE', 'DATABASE_TABLE', 'CODE_SYMBOL', 'MESSAGE_OPERATION'
    ));
