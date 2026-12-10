CREATE TABLE chunk_embedding (
    id UUID PRIMARY KEY,
    chunk_id UUID NOT NULL,
    model_identifier VARCHAR(300) NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'PENDING',
    source_content_hash VARCHAR(64) NOT NULL,
    attempt_count INTEGER NOT NULL DEFAULT 0,
    requested_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    available_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    ready_at TIMESTAMPTZ,
    failed_at TIMESTAMPTZ,
    deleted_at TIMESTAMPTZ,
    last_error TEXT,
    claim_token UUID,
    claim_at TIMESTAMPTZ,
    embedding VECTOR(768),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_chunk_embedding_chunk
        FOREIGN KEY (chunk_id)
        REFERENCES code_chunk (id)
        ON DELETE CASCADE,
    CONSTRAINT uq_chunk_embedding_chunk_model
        UNIQUE (chunk_id, model_identifier),
    CONSTRAINT ck_chunk_embedding_model_not_blank
        CHECK (btrim(model_identifier) <> ''),
    CONSTRAINT ck_chunk_embedding_status
        CHECK (status IN ('PENDING', 'READY', 'FAILED', 'DELETED')),
    CONSTRAINT ck_chunk_embedding_source_content_hash
        CHECK (source_content_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ck_chunk_embedding_attempt_count
        CHECK (attempt_count >= 0),
    CONSTRAINT ck_chunk_embedding_claim
        CHECK (
            (claim_token IS NULL AND claim_at IS NULL)
            OR (
                status = 'PENDING'
                AND claim_token IS NOT NULL
                AND claim_at IS NOT NULL
            )
        ),
    CONSTRAINT ck_chunk_embedding_lifecycle
        CHECK (
            (
                status = 'PENDING'
                AND embedding IS NULL
                AND ready_at IS NULL
                AND failed_at IS NULL
                AND deleted_at IS NULL
            )
            OR (
                status = 'READY'
                AND embedding IS NOT NULL
                AND ready_at IS NOT NULL
                AND failed_at IS NULL
                AND deleted_at IS NULL
                AND claim_token IS NULL
                AND claim_at IS NULL
            )
            OR (
                status = 'FAILED'
                AND embedding IS NULL
                AND failed_at IS NOT NULL
                AND last_error IS NOT NULL
                AND btrim(last_error) <> ''
                AND deleted_at IS NULL
                AND claim_token IS NULL
                AND claim_at IS NULL
            )
            OR (
                status = 'DELETED'
                AND embedding IS NULL
                AND deleted_at IS NOT NULL
                AND claim_token IS NULL
                AND claim_at IS NULL
            )
        )
);

COMMENT ON COLUMN chunk_embedding.embedding IS
    'The column type fixes the vector dimensions and the HNSW operator class fixes the cosine metric; '
    'model_identifier names the model that produced the vector, and readers filter by it.';

CREATE INDEX idx_chunk_embedding_pending
    ON chunk_embedding (available_at, updated_at)
    WHERE status = 'PENDING';

CREATE INDEX idx_chunk_embedding_cosine_hnsw
    ON chunk_embedding
    USING HNSW (embedding vector_cosine_ops)
    WHERE status = 'READY';
