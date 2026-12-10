CREATE TABLE architecture_projection_frontier (
    service_id UUID PRIMARY KEY,
    indexed_commit_id UUID,
    requested_generation BIGINT NOT NULL DEFAULT 0,
    completed_generation BIGINT NOT NULL DEFAULT 0,
    status VARCHAR(32) NOT NULL DEFAULT 'NOT_BUILT',
    analysis_contract_version INTEGER,
    resolver_set_version VARCHAR(64),
    last_error TEXT,
    requested_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    projection_content_hash VARCHAR(64),
    CONSTRAINT fk_architecture_projection_frontier_service
        FOREIGN KEY (service_id) REFERENCES registered_service (id) ON DELETE CASCADE,
    CONSTRAINT fk_architecture_projection_frontier_commit
        FOREIGN KEY (indexed_commit_id) REFERENCES indexed_commit (id) ON DELETE CASCADE,
    CONSTRAINT ck_architecture_projection_frontier_generation
        CHECK (requested_generation >= 0 AND completed_generation >= 0
            AND completed_generation <= requested_generation),
    CONSTRAINT ck_architecture_projection_frontier_status
        CHECK (status IN ('NOT_BUILT', 'REINDEX_REQUIRED', 'PENDING', 'READY', 'FAILED')),
    CONSTRAINT ck_architecture_projection_frontier_analysis_version
        CHECK (analysis_contract_version IS NULL OR analysis_contract_version > 0),
    CONSTRAINT ck_architecture_projection_frontier_resolver_version
        CHECK (resolver_set_version IS NULL OR resolver_set_version ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ck_architecture_projection_frontier_error
        CHECK (status <> 'FAILED' OR (last_error IS NOT NULL AND btrim(last_error) <> '')),
    CONSTRAINT ck_architecture_projection_frontier_ready
        CHECK (
            status <> 'READY'
            OR (
                indexed_commit_id IS NOT NULL
                AND requested_generation = completed_generation
                AND analysis_contract_version IS NOT NULL
                AND resolver_set_version IS NOT NULL
                AND completed_at IS NOT NULL
            )
        ),
    CONSTRAINT ck_architecture_projection_frontier_content_hash
        CHECK (
            projection_content_hash IS NULL
            OR projection_content_hash ~ '^[0-9a-f]{64}$'
        )
);

COMMENT ON COLUMN architecture_projection_frontier.projection_content_hash IS
    'SHA-256 of the canonical materialized interaction, resource, and support set.';
