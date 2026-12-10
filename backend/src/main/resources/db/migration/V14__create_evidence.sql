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

CREATE INDEX idx_evidence_file_active
    ON evidence (indexed_file_id, retired_at);

CREATE INDEX idx_evidence_provenance_lookup
    ON evidence (repository_id, commit_sha, file_path, start_line);

CREATE INDEX idx_evidence_analyzer
    ON evidence (analyzer_name, analyzer_version);

COMMENT ON TABLE evidence IS
    'Immutable source provenance. File replacement retires evidence instead of deleting citations used by chat history.';
