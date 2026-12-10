-- Architecture facts and chunks depend on immutable files from the indexing engine.
CREATE TABLE architecture_node (
    id UUID PRIMARY KEY,
    service_id UUID NOT NULL,
    node_type VARCHAR(40) NOT NULL,
    stable_key VARCHAR(500) NOT NULL,
    display_name VARCHAR(500) NOT NULL,
    attributes JSONB NOT NULL DEFAULT '{}'::JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_architecture_node_service
        FOREIGN KEY (service_id)
        REFERENCES registered_service (id)
        ON DELETE CASCADE,
    CONSTRAINT uq_architecture_node_stable_key
        UNIQUE (service_id, node_type, stable_key),
    CONSTRAINT uq_architecture_node_id_service
        UNIQUE (id, service_id),
    CONSTRAINT ck_architecture_node_type
        CHECK (
            node_type IN (
                'SERVICE',
                'API_ENDPOINT',
                'KAFKA_TOPIC',
                'KAFKA_EVENT',
                'DATABASE',
                'DATABASE_TABLE',
                'CODE_SYMBOL'
            )
        ),
    CONSTRAINT ck_architecture_node_stable_key_not_blank
        CHECK (btrim(stable_key) <> ''),
    CONSTRAINT ck_architecture_node_display_name_not_blank
        CHECK (btrim(display_name) <> ''),
    CONSTRAINT ck_architecture_node_attributes_object
        CHECK (jsonb_typeof(attributes) = 'object')
);

CREATE TABLE architecture_relation (
    id UUID PRIMARY KEY,
    service_id UUID NOT NULL,
    source_node_id UUID NOT NULL,
    target_node_id UUID NOT NULL,
    relation_type VARCHAR(40) NOT NULL,
    stable_key VARCHAR(500) NOT NULL,
    attributes JSONB NOT NULL DEFAULT '{}'::JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_architecture_relation_service
        FOREIGN KEY (service_id)
        REFERENCES registered_service (id)
        ON DELETE CASCADE,
    CONSTRAINT fk_architecture_relation_source
        FOREIGN KEY (source_node_id, service_id)
        REFERENCES architecture_node (id, service_id)
        ON DELETE CASCADE,
    CONSTRAINT fk_architecture_relation_target
        FOREIGN KEY (target_node_id)
        REFERENCES architecture_node (id)
        ON DELETE CASCADE,
    CONSTRAINT uq_architecture_relation_stable_key
        UNIQUE (service_id, relation_type, stable_key),
    CONSTRAINT uq_architecture_relation_edge
        UNIQUE (service_id, source_node_id, target_node_id, relation_type),
    CONSTRAINT uq_architecture_relation_id_service
        UNIQUE (id, service_id),
    CONSTRAINT ck_architecture_relation_type
        CHECK (
            relation_type IN (
                'CALLS_HTTP',
                'PRODUCES_EVENT',
                'CONSUMES_EVENT',
                'READS_TABLE',
                'WRITES_TABLE',
                'REFERENCES_TABLE',
                'EXPOSES_API'
            )
        ),
    CONSTRAINT ck_architecture_relation_stable_key_not_blank
        CHECK (btrim(stable_key) <> ''),
    CONSTRAINT ck_architecture_relation_attributes_object
        CHECK (jsonb_typeof(attributes) = 'object')
);

CREATE TABLE evidence (
    id UUID PRIMARY KEY,
    service_id UUID NOT NULL,
    indexed_file_id UUID NOT NULL,
    repository_id UUID NOT NULL,
    file_path TEXT NOT NULL,
    start_line INTEGER NOT NULL,
    end_line INTEGER NOT NULL,
    commit_sha VARCHAR(64) NOT NULL,
    analyzer_name VARCHAR(160) NOT NULL,
    analyzer_version VARCHAR(120) NOT NULL,
    confidence NUMERIC(5, 4) NOT NULL,
    fingerprint VARCHAR(64) NOT NULL,
    retired_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_evidence_indexed_file
        FOREIGN KEY (indexed_file_id, service_id, repository_id, commit_sha, file_path)
        REFERENCES indexed_file (id, service_id, repository_id, commit_sha, path)
        ON DELETE CASCADE,
    CONSTRAINT uq_evidence_file_fingerprint
        UNIQUE (indexed_file_id, fingerprint),
    CONSTRAINT uq_evidence_id_service
        UNIQUE (id, service_id),
    CONSTRAINT ck_evidence_file_path_not_blank
        CHECK (btrim(file_path) <> '' AND octet_length(file_path) <= 2000),
    CONSTRAINT ck_evidence_line_range
        CHECK (start_line >= 1 AND end_line >= start_line),
    CONSTRAINT ck_evidence_commit_sha
        CHECK (commit_sha ~ '^[0-9a-f]{40}([0-9a-f]{24})?$'),
    CONSTRAINT ck_evidence_analyzer_name_not_blank
        CHECK (btrim(analyzer_name) <> ''),
    CONSTRAINT ck_evidence_analyzer_version_not_blank
        CHECK (btrim(analyzer_version) <> ''),
    CONSTRAINT ck_evidence_confidence
        CHECK (confidence >= 0.0000 AND confidence <= 1.0000),
    CONSTRAINT ck_evidence_fingerprint
        CHECK (fingerprint ~ '^[0-9a-f]{64}$')
);

CREATE TABLE code_chunk (
    id UUID PRIMARY KEY,
    service_id UUID NOT NULL,
    indexed_file_id UUID NOT NULL,
    stable_key VARCHAR(500) NOT NULL,
    ordinal INTEGER NOT NULL,
    start_line INTEGER NOT NULL,
    end_line INTEGER NOT NULL,
    content TEXT,
    searchable_text TEXT NOT NULL,
    content_hash VARCHAR(64) NOT NULL,
    parser_name VARCHAR(160) NOT NULL,
    parser_version VARCHAR(120) NOT NULL,
    chunker_version VARCHAR(120) NOT NULL,
    search_vector TSVECTOR GENERATED ALWAYS AS (
        to_tsvector('simple'::REGCONFIG, searchable_text)
    ) STORED,
    retired_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_code_chunk_indexed_file
        FOREIGN KEY (indexed_file_id, service_id)
        REFERENCES indexed_file (id, service_id)
        ON DELETE CASCADE,
    CONSTRAINT uq_code_chunk_file_stable_key
        UNIQUE (indexed_file_id, stable_key),
    CONSTRAINT uq_code_chunk_content_location
        UNIQUE (
            indexed_file_id,
            start_line,
            end_line,
            content_hash,
            parser_version,
            chunker_version
        ),
    CONSTRAINT uq_code_chunk_id_service
        UNIQUE (id, service_id),
    CONSTRAINT ck_code_chunk_stable_key_not_blank
        CHECK (btrim(stable_key) <> ''),
    CONSTRAINT ck_code_chunk_ordinal
        CHECK (ordinal >= 0),
    CONSTRAINT ck_code_chunk_line_range
        CHECK (start_line >= 1 AND end_line >= start_line),
    CONSTRAINT ck_code_chunk_searchable_text_not_blank
        CHECK (btrim(searchable_text) <> ''),
    CONSTRAINT ck_code_chunk_content_hash
        CHECK (content_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ck_code_chunk_parser_name_not_blank
        CHECK (btrim(parser_name) <> ''),
    CONSTRAINT ck_code_chunk_parser_version_not_blank
        CHECK (btrim(parser_version) <> ''),
    CONSTRAINT ck_code_chunk_chunker_version_not_blank
        CHECK (btrim(chunker_version) <> '')
);

CREATE TABLE architecture_node_evidence (
    service_id UUID NOT NULL,
    node_id UUID NOT NULL,
    evidence_id UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_architecture_node_evidence
        PRIMARY KEY (node_id, evidence_id),
    CONSTRAINT fk_architecture_node_evidence_node
        FOREIGN KEY (node_id, service_id)
        REFERENCES architecture_node (id, service_id)
        ON DELETE CASCADE,
    CONSTRAINT fk_architecture_node_evidence_evidence
        FOREIGN KEY (evidence_id, service_id)
        REFERENCES evidence (id, service_id)
        ON DELETE CASCADE
);

CREATE TABLE architecture_relation_evidence (
    service_id UUID NOT NULL,
    relation_id UUID NOT NULL,
    evidence_id UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_architecture_relation_evidence
        PRIMARY KEY (relation_id, evidence_id),
    CONSTRAINT fk_architecture_relation_evidence_relation
        FOREIGN KEY (relation_id, service_id)
        REFERENCES architecture_relation (id, service_id)
        ON DELETE CASCADE,
    CONSTRAINT fk_architecture_relation_evidence_evidence
        FOREIGN KEY (evidence_id, service_id)
        REFERENCES evidence (id, service_id)
        ON DELETE CASCADE
);

CREATE TABLE code_chunk_evidence (
    service_id UUID NOT NULL,
    chunk_id UUID NOT NULL,
    evidence_id UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_code_chunk_evidence
        PRIMARY KEY (chunk_id, evidence_id),
    CONSTRAINT fk_code_chunk_evidence_chunk
        FOREIGN KEY (chunk_id, service_id)
        REFERENCES code_chunk (id, service_id)
        ON DELETE CASCADE,
    CONSTRAINT fk_code_chunk_evidence_evidence
        FOREIGN KEY (evidence_id, service_id)
        REFERENCES evidence (id, service_id)
        ON DELETE CASCADE
);

CREATE INDEX idx_architecture_node_service_type
    ON architecture_node (service_id, node_type);

CREATE INDEX idx_architecture_node_api_identifier
    ON architecture_node (
        service_id,
        (attributes ->> 'httpMethod'),
        (attributes ->> 'path')
    )
    WHERE node_type = 'API_ENDPOINT';

CREATE INDEX idx_architecture_node_topic_identifier
    ON architecture_node (
        service_id,
        (attributes ->> 'topic')
    )
    WHERE node_type IN ('KAFKA_TOPIC', 'KAFKA_EVENT');

CREATE INDEX idx_architecture_node_table_identifier
    ON architecture_node (
        service_id,
        (attributes ->> 'database'),
        (attributes ->> 'schema'),
        (attributes ->> 'table')
    )
    WHERE node_type = 'DATABASE_TABLE';

CREATE INDEX idx_architecture_relation_service_type
    ON architecture_relation (service_id, relation_type);

CREATE INDEX idx_architecture_relation_source_type
    ON architecture_relation (source_node_id, relation_type);

CREATE INDEX idx_architecture_relation_target_type
    ON architecture_relation (target_node_id, relation_type);

CREATE INDEX idx_evidence_file_active
    ON evidence (indexed_file_id, retired_at);

CREATE INDEX idx_evidence_provenance_lookup
    ON evidence (repository_id, commit_sha, file_path, start_line);

CREATE INDEX idx_evidence_analyzer
    ON evidence (analyzer_name, analyzer_version);

CREATE INDEX idx_architecture_node_evidence_evidence
    ON architecture_node_evidence (evidence_id);

CREATE INDEX idx_architecture_relation_evidence_evidence
    ON architecture_relation_evidence (evidence_id);

CREATE INDEX idx_code_chunk_evidence_evidence
    ON code_chunk_evidence (evidence_id);

CREATE INDEX idx_code_chunk_file_active_ordinal
    ON code_chunk (indexed_file_id, retired_at, ordinal);

CREATE INDEX idx_code_chunk_search_vector
    ON code_chunk
    USING GIN (search_vector);

CREATE VIEW active_evidence AS
SELECT evidence.*
FROM evidence
JOIN indexed_file
    ON indexed_file.id = evidence.indexed_file_id
WHERE evidence.retired_at IS NULL
  AND indexed_file.retired_at IS NULL
  AND indexed_file.status = 'INDEXED';

CREATE VIEW supported_architecture_node AS
SELECT node.*
FROM architecture_node node
WHERE EXISTS (
    SELECT 1
    FROM architecture_node_evidence link
    JOIN active_evidence
        ON active_evidence.id = link.evidence_id
    WHERE link.node_id = node.id
);

CREATE VIEW supported_architecture_relation AS
SELECT relation.*
FROM architecture_relation relation
WHERE EXISTS (
    SELECT 1
    FROM architecture_relation_evidence link
    JOIN active_evidence
        ON active_evidence.id = link.evidence_id
    WHERE link.relation_id = relation.id
)
AND EXISTS (
    SELECT 1
    FROM supported_architecture_node source_node
    WHERE source_node.id = relation.source_node_id
)
AND EXISTS (
    SELECT 1
    FROM supported_architecture_node target_node
    WHERE target_node.id = relation.target_node_id
);

CREATE VIEW active_code_chunk AS
SELECT chunk.*
FROM code_chunk chunk
JOIN indexed_file
    ON indexed_file.id = chunk.indexed_file_id
WHERE chunk.retired_at IS NULL
  AND indexed_file.retired_at IS NULL
  AND indexed_file.status = 'INDEXED';

COMMENT ON TABLE evidence IS
    'Immutable source provenance. File replacement retires evidence instead of deleting citations used by chat history.';

COMMENT ON VIEW supported_architecture_node IS
    'Current nodes with at least one non-retired evidence source from an indexed file.';

COMMENT ON VIEW supported_architecture_relation IS
    'Current relations with active evidence and currently supported endpoints.';
