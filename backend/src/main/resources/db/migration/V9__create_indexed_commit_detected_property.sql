CREATE TABLE indexed_commit_detected_property (
    indexed_commit_id UUID NOT NULL,
    ordinal SMALLINT NOT NULL,
    property_key VARCHAR(64) NOT NULL,
    property_value VARCHAR(255) NOT NULL,
    confidence DOUBLE PRECISION NOT NULL,
    dominance_weight BIGINT NOT NULL,
    supporting_signal_count INTEGER NOT NULL,
    evidence JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_indexed_commit_detected_property
        PRIMARY KEY (indexed_commit_id, property_key),
    CONSTRAINT fk_detected_property_indexed_commit
        FOREIGN KEY (indexed_commit_id)
        REFERENCES indexed_commit (id)
        ON DELETE CASCADE,
    CONSTRAINT uq_detected_property_ordinal
        UNIQUE (indexed_commit_id, ordinal),
    CONSTRAINT ck_detected_property_ordinal
        CHECK (ordinal > 0),
    CONSTRAINT ck_detected_property_key
        CHECK (
            btrim(property_key) <> ''
            AND property_key ~ '^[A-Z][A-Z0-9_]{0,63}$'
        ),
    CONSTRAINT ck_detected_property_value
        CHECK (btrim(property_value) <> ''),
    CONSTRAINT ck_detected_property_confidence
        CHECK (confidence >= 0 AND confidence <= 1),
    CONSTRAINT ck_detected_property_dominance_weight
        CHECK (dominance_weight > 0),
    CONSTRAINT ck_detected_property_supporting_signal_count
        CHECK (supporting_signal_count > 0),
    CONSTRAINT ck_detected_property_evidence
        CHECK (
            jsonb_typeof(evidence) = 'array'
            AND evidence <> '[]'::JSONB
        )
);

COMMENT ON TABLE indexed_commit_detected_property IS
    'Ordered repository technology properties derived from evidence at one immutable indexed commit.';
