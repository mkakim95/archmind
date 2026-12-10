 -- A node can be observed by several files. Keep each attribute snapshot beside
-- the evidence that produced it so active reads never expose attributes from a
-- retired DDL, entity, or analyzer result.
-- Existing links intentionally retain the empty default: mutable node
-- attributes cannot be assigned to one historical evidence source safely.
-- A one-time full reindex repopulates the snapshots from analyzer observations.
ALTER TABLE architecture_node_evidence
    ADD COLUMN observed_attributes JSONB NOT NULL DEFAULT '{}'::JSONB,
    ADD CONSTRAINT ck_architecture_node_evidence_observed_attributes_object
        CHECK (jsonb_typeof(observed_attributes) = 'object');

CREATE OR REPLACE VIEW supported_architecture_node AS
SELECT node.id,
       node.service_id,
       node.node_type,
       node.stable_key,
       node.display_name,
       CASE
           WHEN observation.observed_attributes <> '{}'::JSONB
               THEN CASE
                   WHEN jsonb_typeof(
                           observation.observed_attributes -> 'definition'
                        ) = 'object'
                       THEN jsonb_set(
                           observation.observed_attributes,
                           '{definition,evidenceId}',
                           to_jsonb(observation.evidence_id::TEXT),
                           TRUE
                       )
                   ELSE observation.observed_attributes
               END
           WHEN node.node_type = 'DATABASE_TABLE'
               THEN node.attributes - 'columns' - 'primaryKey' - 'definition'
           ELSE node.attributes
       END AS attributes,
       node.created_at,
       node.updated_at
FROM architecture_node node
JOIN LATERAL (
    SELECT link.observed_attributes,
           evidence.id AS evidence_id
    FROM architecture_node_evidence link
    JOIN active_evidence evidence
        ON evidence.id = link.evidence_id
    WHERE link.node_id = node.id
    ORDER BY
        CASE
            WHEN link.observed_attributes #>> '{definition,authority}' = 'DECLARED'
                THEN 30
            WHEN link.observed_attributes #>> '{definition,authority}' = 'MAPPED'
                THEN 20
            WHEN link.observed_attributes #>> '{definition,authority}' = 'INFERRED'
                THEN 10
            WHEN link.observed_attributes ? 'definition'
                THEN 5
            ELSE 0
        END DESC,
        CASE
            WHEN jsonb_typeof(
                    link.observed_attributes #> '{definition,columns}'
                 ) = 'array'
            THEN jsonb_array_length(
                    link.observed_attributes #> '{definition,columns}'
                 )
            ELSE 0
        END DESC,
        evidence.confidence DESC,
        evidence.file_path,
        evidence.start_line,
        evidence.id
    LIMIT 1
) observation ON TRUE;

COMMENT ON COLUMN architecture_node_evidence.observed_attributes IS
    'Analyzer attributes exactly as observed by this evidence source; active views choose only non-retired observations.';
