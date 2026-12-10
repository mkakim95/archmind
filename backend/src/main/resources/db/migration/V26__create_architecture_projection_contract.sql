CREATE TABLE architecture_projection_contract (
    id SMALLINT PRIMARY KEY DEFAULT 1,
    analysis_contract_version INTEGER NOT NULL,
    resolver_set_version VARCHAR(64) NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_architecture_projection_contract_singleton CHECK (id = 1),
    CONSTRAINT ck_architecture_projection_contract_analysis_version
        CHECK (analysis_contract_version > 0),
    CONSTRAINT ck_architecture_projection_contract_resolver_version
        CHECK (resolver_set_version ~ '^[0-9a-f]{64}$')
);

INSERT INTO architecture_projection_contract (
    id,
    analysis_contract_version,
    resolver_set_version
) VALUES (
    1,
    2,
    '70fc222ba60b8304fdab2816724093cec8f849ba4ff011125b7216f4402fc69d'
);
