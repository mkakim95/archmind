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

CREATE INDEX idx_code_chunk_active_file_ordinal
    ON code_chunk (indexed_file_id, ordinal)
    WHERE retired_at IS NULL;

CREATE INDEX idx_code_chunk_active_search_vector
    ON code_chunk
    USING GIN (search_vector)
    WHERE retired_at IS NULL;
