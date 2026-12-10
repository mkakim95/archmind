CREATE EXTENSION IF NOT EXISTS pg_trgm;

CREATE INDEX idx_search_node_name ON architecture_node USING gin (lower(display_name) gin_trgm_ops)
    WHERE node_type IN ('API_ENDPOINT', 'KAFKA_TOPIC', 'DATABASE_TABLE');
CREATE INDEX idx_search_service_name ON registered_service USING gin (lower(display_name) gin_trgm_ops)
    WHERE status = 'ACTIVE';

-- Incremental indexing can retain unchanged files from an earlier immutable commit.
-- Keep their actual citation, but never use evidence from a replaced repository/branch.
CREATE VIEW fact_search_evidence AS
SELECT e.*
FROM active_evidence e
JOIN indexed_file f ON f.id = e.indexed_file_id
JOIN indexed_commit ic ON ic.id = f.indexed_commit_id
JOIN service_catalog_entry c ON c.service_id = e.service_id
    AND c.repository_id = e.repository_id AND c.indexed_branch_id = ic.branch_id;

CREATE VIEW fact_search_entry AS
WITH catalog AS NOT MATERIALIZED (
    SELECT s.id AS service_id, s.display_name AS service_name, r.id AS repository_id,
           r.provider, r.remote_uri, c.last_indexed_commit
    FROM registered_service s
    JOIN service_catalog_entry c ON c.service_id = s.id
    JOIN source_repository r ON r.id = c.repository_id
    WHERE s.status = 'ACTIVE' AND r.status = 'REGISTERED' AND c.last_indexing_status = 'SUCCEEDED'
)
SELECT n.id, n.node_type AS kind, n.display_name AS name, c.service_id, c.service_name,
       c.repository_id, c.provider, c.remote_uri, e.commit_sha, e.file_path, e.start_line, e.end_line
FROM architecture_node n
JOIN catalog c ON c.service_id = n.service_id
JOIN LATERAL (
    SELECT e.commit_sha, e.file_path, e.start_line, e.end_line
    FROM architecture_node_evidence link
    JOIN fact_search_evidence e ON e.id = link.evidence_id
    WHERE link.node_id = n.id
    ORDER BY e.confidence DESC, e.file_path, e.start_line, e.id
    LIMIT 1
) e ON TRUE
WHERE n.node_type IN ('API_ENDPOINT', 'KAFKA_TOPIC', 'DATABASE_TABLE')
UNION ALL
SELECT service_id, 'SERVICE', service_name, service_id, service_name, repository_id,
       provider, remote_uri, last_indexed_commit, NULL, NULL, NULL FROM catalog;
