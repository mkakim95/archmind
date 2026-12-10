CREATE VIEW active_evidence AS
SELECT evidence.*
FROM evidence
JOIN indexed_file
    ON indexed_file.id = evidence.indexed_file_id
WHERE evidence.retired_at IS NULL
  AND indexed_file.retired_at IS NULL
  AND indexed_file.status = 'INDEXED';

CREATE VIEW supported_architecture_node AS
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

COMMENT ON VIEW supported_architecture_node IS
    'Current nodes with at least one non-retired evidence source from an indexed file.';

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

COMMENT ON VIEW supported_architecture_relation IS
    'Current relations with active evidence and currently supported endpoints.';

CREATE VIEW active_code_chunk AS
SELECT chunk.*
FROM code_chunk chunk
JOIN indexed_file
    ON indexed_file.id = chunk.indexed_file_id
WHERE chunk.retired_at IS NULL
  AND indexed_file.retired_at IS NULL
  AND indexed_file.status = 'INDEXED';

CREATE VIEW active_service_resource_interaction AS
SELECT interaction.*
FROM service_resource_interaction interaction
JOIN architecture_projection_frontier frontier
  ON frontier.service_id = interaction.service_id
JOIN architecture_projection_contract contract
  ON contract.id = 1
JOIN indexed_commit indexed
  ON indexed.id = interaction.indexed_commit_id
JOIN service_catalog_entry catalog
  ON catalog.service_id = interaction.service_id
JOIN registered_service service
  ON service.id = interaction.service_id
WHERE frontier.status = 'READY'
  AND frontier.indexed_commit_id = interaction.indexed_commit_id
  AND frontier.analysis_contract_version = contract.analysis_contract_version
  AND frontier.resolver_set_version = contract.resolver_set_version
  AND indexed.commit_sha = catalog.last_indexed_commit
  AND catalog.last_indexing_status = 'SUCCEEDED'
  AND service.status = 'ACTIVE'
  AND NOT EXISTS (
      SELECT 1
      FROM unnest(interaction.required_evidence_roles) required(role)
      WHERE NOT EXISTS (
          SELECT 1
          FROM service_resource_interaction_evidence support
          JOIN active_evidence evidence ON evidence.id = support.evidence_id
          WHERE support.interaction_id = interaction.id
            AND support.support_role = required.role
      )
  );

COMMENT ON VIEW active_service_resource_interaction IS
    'Confirmed or diagnostic service-resource interactions whose projection, commit, contract, and required provenance are current.';
