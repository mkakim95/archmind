CREATE TABLE repository_commit (
    id UUID PRIMARY KEY,
    repository_id UUID NOT NULL,
    commit_sha VARCHAR(64) NOT NULL,
    authored_at TIMESTAMPTZ,
    committed_at TIMESTAMPTZ,
    metadata JSONB NOT NULL DEFAULT '{}'::JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_repository_commit_repository
        FOREIGN KEY (repository_id)
        REFERENCES source_repository (id)
        ON DELETE CASCADE,
    CONSTRAINT uq_repository_commit_repository_sha
        UNIQUE (repository_id, commit_sha),
    CONSTRAINT uq_repository_commit_id_repository
        UNIQUE (id, repository_id),
    CONSTRAINT uq_repository_commit_id_repository_sha
        UNIQUE (id, repository_id, commit_sha),
    CONSTRAINT ck_repository_commit_sha
        CHECK (commit_sha ~ '^[0-9a-f]{40}([0-9a-f]{24})?$'),
    CONSTRAINT ck_repository_commit_metadata_object
        CHECK (jsonb_typeof(metadata) = 'object')
);

CREATE TABLE indexed_commit (
    id UUID PRIMARY KEY,
    service_id UUID NOT NULL,
    repository_id UUID NOT NULL,
    branch_id UUID NOT NULL,
    commit_id UUID NOT NULL,
    commit_sha VARCHAR(64) NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'PENDING',
    attempt_count INTEGER NOT NULL DEFAULT 0,
    started_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,
    last_error TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_indexed_commit_repository
        FOREIGN KEY (repository_id, service_id)
        REFERENCES source_repository (id, service_id)
        ON DELETE CASCADE,
    CONSTRAINT fk_indexed_commit_branch
        FOREIGN KEY (branch_id, repository_id)
        REFERENCES repository_branch (id, repository_id)
        ON DELETE CASCADE,
    CONSTRAINT fk_indexed_commit_commit
        FOREIGN KEY (commit_id, repository_id, commit_sha)
        REFERENCES repository_commit (id, repository_id, commit_sha)
        ON DELETE CASCADE,
    CONSTRAINT uq_indexed_commit_repository_branch_commit
        UNIQUE (repository_id, branch_id, commit_id),
    CONSTRAINT uq_indexed_commit_identity
        UNIQUE (id, service_id, repository_id, commit_sha),
    CONSTRAINT ck_indexed_commit_sha
        CHECK (commit_sha ~ '^[0-9a-f]{40}([0-9a-f]{24})?$'),
    CONSTRAINT ck_indexed_commit_status
        CHECK (
            status IN (
                'PENDING', 'RUNNING', 'EMBEDDING_PENDING',
                'SUCCEEDED', 'FAILED', 'RETIRED'
            )
        ),
    CONSTRAINT ck_indexed_commit_attempt_count
        CHECK (attempt_count >= 0),
    CONSTRAINT ck_indexed_commit_started_at
        CHECK (status <> 'RUNNING' OR started_at IS NOT NULL),
    CONSTRAINT ck_indexed_commit_completed_at
        CHECK (status NOT IN ('SUCCEEDED', 'FAILED', 'RETIRED') OR completed_at IS NOT NULL),
    CONSTRAINT ck_indexed_commit_last_error
        CHECK (status <> 'FAILED' OR (last_error IS NOT NULL AND btrim(last_error) <> ''))
);

CREATE TABLE indexing_job (
    id UUID PRIMARY KEY,
    indexed_commit_id UUID NOT NULL,
    job_type VARCHAR(32) NOT NULL,
    trigger_type VARCHAR(24) NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'ACCEPTED',
    idempotency_key VARCHAR(500) NOT NULL,
    provider VARCHAR(32) NOT NULL,
    provider_project_id BIGINT NOT NULL,
    repository_url TEXT NOT NULL,
    branch_name VARCHAR(255) NOT NULL,
    before_commit_sha VARCHAR(64),
    attempt_count INTEGER NOT NULL DEFAULT 0,
    claim_at TIMESTAMPTZ,
    heartbeat_at TIMESTAMPTZ,
    available_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    total_files INTEGER NOT NULL DEFAULT 0,
    processed_files INTEGER NOT NULL DEFAULT 0,
    skipped_files INTEGER NOT NULL DEFAULT 0,
    deleted_files INTEGER NOT NULL DEFAULT 0,
    failed_files INTEGER NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    started_at TIMESTAMPTZ,
    finished_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    last_error TEXT,
    failure_detail TEXT,
    CONSTRAINT fk_indexing_job_indexed_commit
        FOREIGN KEY (indexed_commit_id)
        REFERENCES indexed_commit (id)
        ON DELETE CASCADE,
    CONSTRAINT uq_indexing_job_commit_type
        UNIQUE (indexed_commit_id, job_type),
    CONSTRAINT uq_indexing_job_idempotency
        UNIQUE (idempotency_key),
    CONSTRAINT ck_indexing_job_type
        CHECK (job_type IN ('FULL', 'INCREMENTAL')),
    CONSTRAINT ck_indexing_job_trigger_type
        CHECK (trigger_type IN ('WEBHOOK', 'MANUAL')),
    CONSTRAINT ck_indexing_job_status
        CHECK (
            status IN (
                'ACCEPTED', 'RUNNING', 'EMBEDDING_PENDING',
                'COMPLETED', 'RETRYABLE', 'FAILED', 'SUPERSEDED'
            )
        ),
    CONSTRAINT ck_indexing_job_provider
        CHECK (provider IN ('GITLAB', 'GITHUB')),
    CONSTRAINT ck_indexing_job_project_id
        CHECK (provider_project_id > 0),
    CONSTRAINT ck_indexing_job_repository_url
        CHECK (btrim(repository_url) <> ''),
    CONSTRAINT ck_indexing_job_branch_name
        CHECK (btrim(branch_name) <> ''),
    CONSTRAINT ck_indexing_job_before_commit_sha
        CHECK (
            before_commit_sha IS NULL
            OR before_commit_sha ~ '^[0-9a-f]{40}([0-9a-f]{24})?$'
        ),
    CONSTRAINT ck_indexing_job_attempt_count
        CHECK (attempt_count >= 0),
    CONSTRAINT ck_indexing_job_claim
        CHECK (
            status <> 'RUNNING'
            OR (claim_at IS NOT NULL AND heartbeat_at IS NOT NULL)
        ),
    CONSTRAINT ck_indexing_job_finished
        CHECK (
            status NOT IN ('COMPLETED', 'FAILED', 'SUPERSEDED')
            OR finished_at IS NOT NULL
        ),
    CONSTRAINT ck_indexing_job_failure
        CHECK (
            status NOT IN ('RETRYABLE', 'FAILED', 'SUPERSEDED')
            OR (last_error IS NOT NULL AND btrim(last_error) <> '')
        ),
    CONSTRAINT ck_indexing_job_counts
        CHECK (
            total_files >= 0
            AND processed_files >= 0
            AND skipped_files >= 0
            AND deleted_files >= 0
            AND failed_files >= 0
            AND processed_files + skipped_files + deleted_files + failed_files <= total_files
        )
);

CREATE TABLE indexed_file (
    id UUID PRIMARY KEY,
    indexed_commit_id UUID NOT NULL,
    service_id UUID NOT NULL,
    repository_id UUID NOT NULL,
    commit_sha VARCHAR(64) NOT NULL,
    path TEXT NOT NULL,
    content_hash VARCHAR(64) NOT NULL,
    language VARCHAR(80),
    byte_size BIGINT,
    status VARCHAR(24) NOT NULL DEFAULT 'DISCOVERED',
    parser_version VARCHAR(120),
    -- NULL identifies files indexed before detection was available. An empty
    -- array means the file was inspected and produced no technology signals.
    technology_signals JSONB,
    indexed_at TIMESTAMPTZ,
    retired_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_indexed_file_indexed_commit
        FOREIGN KEY (indexed_commit_id, service_id, repository_id, commit_sha)
        REFERENCES indexed_commit (id, service_id, repository_id, commit_sha)
        ON DELETE CASCADE,
    CONSTRAINT uq_indexed_file_commit_path
        UNIQUE (indexed_commit_id, path),
    CONSTRAINT uq_indexed_file_id_service
        UNIQUE (id, service_id),
    CONSTRAINT uq_indexed_file_provenance
        UNIQUE (id, service_id, repository_id, commit_sha, path),
    CONSTRAINT ck_indexed_file_sha
        CHECK (commit_sha ~ '^[0-9a-f]{40}([0-9a-f]{24})?$'),
    CONSTRAINT ck_indexed_file_path
        CHECK (
            btrim(path) <> ''
            AND octet_length(path) <= 2000
            AND path !~ '^/'
            AND path !~ '(^|/)\.\.(/|$)'
        ),
    CONSTRAINT ck_indexed_file_content_hash
        CHECK (content_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ck_indexed_file_language_not_blank
        CHECK (language IS NULL OR btrim(language) <> ''),
    CONSTRAINT ck_indexed_file_byte_size
        CHECK (byte_size IS NULL OR byte_size >= 0),
    CONSTRAINT ck_indexed_file_status
        CHECK (status IN ('DISCOVERED', 'INDEXING', 'INDEXED', 'FAILED', 'RETIRED')),
    CONSTRAINT ck_indexed_file_parser_version_not_blank
        CHECK (parser_version IS NULL OR btrim(parser_version) <> ''),
    CONSTRAINT ck_indexed_file_technology_signals_array
        CHECK (
            technology_signals IS NULL
            OR jsonb_typeof(technology_signals) = 'array'
        ),
    CONSTRAINT ck_indexed_file_indexed_at
        CHECK (status <> 'INDEXED' OR indexed_at IS NOT NULL),
    CONSTRAINT ck_indexed_file_retirement
        CHECK ((status = 'RETIRED') = (retired_at IS NOT NULL))
);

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

COMMENT ON COLUMN indexed_file.technology_signals IS
    'Repository technology signals emitted while indexing this immutable file snapshot.';

COMMENT ON TABLE indexed_commit_detected_property IS
    'Ordered repository technology properties derived from evidence at one immutable indexed commit.';

CREATE INDEX idx_indexed_commit_branch_status
    ON indexed_commit (branch_id, status);

CREATE INDEX idx_indexed_commit_commit
    ON indexed_commit (commit_id);

CREATE INDEX idx_indexed_commit_status
    ON indexed_commit (status, updated_at)
    WHERE status IN ('PENDING', 'RUNNING', 'FAILED');

CREATE INDEX idx_indexing_job_actionable_status
    ON indexing_job (available_at, created_at)
    WHERE status IN ('ACCEPTED', 'RETRYABLE');

CREATE INDEX idx_indexing_job_stale_lease
    ON indexing_job (heartbeat_at)
    WHERE status = 'RUNNING';

CREATE INDEX idx_indexing_job_recent_commit
    ON indexing_job (indexed_commit_id, created_at DESC);

CREATE INDEX idx_indexing_job_branch_order
    ON indexing_job (created_at, id)
    WHERE status IN ('ACCEPTED', 'RUNNING', 'EMBEDDING_PENDING', 'RETRYABLE');

CREATE INDEX idx_indexed_file_provenance_lookup
    ON indexed_file (repository_id, commit_sha, path);

CREATE INDEX idx_indexed_file_path
    ON indexed_file (repository_id, path);

CREATE INDEX idx_indexed_file_actionable_status
    ON indexed_file (status, updated_at)
    WHERE status IN ('DISCOVERED', 'INDEXING', 'FAILED');

CREATE UNIQUE INDEX uq_indexed_file_active_repository_path
    ON indexed_file (repository_id, path)
    WHERE retired_at IS NULL;
