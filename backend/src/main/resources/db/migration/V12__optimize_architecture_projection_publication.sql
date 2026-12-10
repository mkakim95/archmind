ALTER TABLE architecture_projection_frontier
    ADD COLUMN projection_content_hash VARCHAR(64),
    ADD CONSTRAINT ck_architecture_projection_frontier_content_hash
        CHECK (
            projection_content_hash IS NULL
            OR projection_content_hash ~ '^[0-9a-f]{64}$'
        );

CREATE OR REPLACE VIEW active_service_resource_interaction AS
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

COMMENT ON COLUMN architecture_projection_frontier.projection_content_hash IS
    'SHA-256 of the canonical materialized interaction, resource, and support set.';

COMMENT ON COLUMN service_resource_interaction.generation IS
    'Generation of the last material content publication; it can lag the completed frontier when content is unchanged.';
