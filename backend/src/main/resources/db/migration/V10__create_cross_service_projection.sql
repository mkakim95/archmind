CREATE TABLE architecture_projection_contract (
    id SMALLINT PRIMARY KEY DEFAULT 1,
    analysis_contract_version INTEGER NOT NULL,
    resolver_set_version VARCHAR(64) NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_architecture_projection_contract_singleton CHECK (id = 1),
    CONSTRAINT ck_architecture_projection_contract_analysis_version
        CHECK (analysis_contract_version > 0),
    CONSTRAINT ck_architecture_projection_contract_resolver_version
        CHECK (resolver_set_version ~ '^[0-9a-f]{64}$')
);

INSERT INTO architecture_projection_contract (
    id,
    analysis_contract_version,
    resolver_set_version
) VALUES (
    1,
    2,
    '70fc222ba60b8304fdab2816724093cec8f849ba4ff011125b7216f4402fc69d'
);

CREATE TABLE canonical_architecture_resource (
    id UUID PRIMARY KEY,
    resource_kind VARCHAR(120) NOT NULL,
    namespace_key VARCHAR(256) NOT NULL,
    canonical_key VARCHAR(1000) NOT NULL,
    display_name VARCHAR(500) NOT NULL,
    attributes JSONB NOT NULL DEFAULT '{}'::JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_canonical_architecture_resource_identity
        UNIQUE (resource_kind, namespace_key, canonical_key),
    CONSTRAINT ck_canonical_architecture_resource_kind CHECK (btrim(resource_kind) <> ''),
    CONSTRAINT ck_canonical_architecture_resource_namespace CHECK (btrim(namespace_key) <> ''),
    CONSTRAINT ck_canonical_architecture_resource_key CHECK (btrim(canonical_key) <> ''),
    CONSTRAINT ck_canonical_architecture_resource_display_name CHECK (btrim(display_name) <> ''),
    CONSTRAINT ck_canonical_architecture_resource_attributes
        CHECK (jsonb_typeof(attributes) = 'object')
);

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
        )
);

CREATE TABLE service_resource_interaction (
    id UUID PRIMARY KEY,
    service_id UUID NOT NULL,
    indexed_commit_id UUID NOT NULL,
    resource_id UUID NOT NULL,
    interaction_type VARCHAR(120) NOT NULL,
    status VARCHAR(24) NOT NULL,
    confidence NUMERIC(5, 4) NOT NULL,
    stable_key VARCHAR(1000) NOT NULL,
    generation BIGINT NOT NULL,
    resolver_name VARCHAR(160) NOT NULL,
    resolver_version VARCHAR(120) NOT NULL,
    required_evidence_roles TEXT[] NOT NULL,
    attributes JSONB NOT NULL DEFAULT '{}'::JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_service_resource_interaction_service
        FOREIGN KEY (service_id) REFERENCES registered_service (id) ON DELETE CASCADE,
    CONSTRAINT fk_service_resource_interaction_commit
        FOREIGN KEY (indexed_commit_id) REFERENCES indexed_commit (id) ON DELETE CASCADE,
    CONSTRAINT fk_service_resource_interaction_resource
        FOREIGN KEY (resource_id) REFERENCES canonical_architecture_resource (id) ON DELETE RESTRICT,
    CONSTRAINT uq_service_resource_interaction_stable_key UNIQUE (service_id, stable_key),
    CONSTRAINT ck_service_resource_interaction_type CHECK (btrim(interaction_type) <> ''),
    CONSTRAINT ck_service_resource_interaction_status
        CHECK (status IN ('CONFIRMED', 'PROBABLE', 'UNRESOLVED')),
    CONSTRAINT ck_service_resource_interaction_confidence
        CHECK (confidence >= 0.0000 AND confidence <= 1.0000),
    CONSTRAINT ck_service_resource_interaction_stable_key CHECK (btrim(stable_key) <> ''),
    CONSTRAINT ck_service_resource_interaction_generation CHECK (generation > 0),
    CONSTRAINT ck_service_resource_interaction_resolver_name CHECK (btrim(resolver_name) <> ''),
    CONSTRAINT ck_service_resource_interaction_resolver_version CHECK (btrim(resolver_version) <> ''),
    CONSTRAINT ck_service_resource_interaction_required_roles
        CHECK (cardinality(required_evidence_roles) > 0),
    CONSTRAINT ck_service_resource_interaction_attributes CHECK (jsonb_typeof(attributes) = 'object')
);

CREATE TABLE service_resource_interaction_node (
    interaction_id UUID NOT NULL,
    node_id UUID NOT NULL,
    support_role VARCHAR(120) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_service_resource_interaction_node
        PRIMARY KEY (interaction_id, node_id, support_role),
    CONSTRAINT fk_service_resource_interaction_node_interaction
        FOREIGN KEY (interaction_id) REFERENCES service_resource_interaction (id) ON DELETE CASCADE,
    CONSTRAINT fk_service_resource_interaction_node_node
        FOREIGN KEY (node_id) REFERENCES architecture_node (id) ON DELETE CASCADE,
    CONSTRAINT ck_service_resource_interaction_node_role CHECK (btrim(support_role) <> '')
);

CREATE TABLE service_resource_interaction_relation (
    interaction_id UUID NOT NULL,
    relation_id UUID NOT NULL,
    support_role VARCHAR(120) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_service_resource_interaction_relation
        PRIMARY KEY (interaction_id, relation_id, support_role),
    CONSTRAINT fk_service_resource_interaction_relation_interaction
        FOREIGN KEY (interaction_id) REFERENCES service_resource_interaction (id) ON DELETE CASCADE,
    CONSTRAINT fk_service_resource_interaction_relation_relation
        FOREIGN KEY (relation_id) REFERENCES architecture_relation (id) ON DELETE CASCADE,
    CONSTRAINT ck_service_resource_interaction_relation_role CHECK (btrim(support_role) <> '')
);

CREATE TABLE service_resource_interaction_evidence (
    interaction_id UUID NOT NULL,
    evidence_id UUID NOT NULL,
    support_role VARCHAR(120) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_service_resource_interaction_evidence
        PRIMARY KEY (interaction_id, evidence_id, support_role),
    CONSTRAINT fk_service_resource_interaction_evidence_interaction
        FOREIGN KEY (interaction_id) REFERENCES service_resource_interaction (id) ON DELETE CASCADE,
    CONSTRAINT fk_service_resource_interaction_evidence_evidence
        FOREIGN KEY (evidence_id) REFERENCES evidence (id) ON DELETE CASCADE,
    CONSTRAINT ck_service_resource_interaction_evidence_role CHECK (btrim(support_role) <> '')
);

CREATE TABLE architecture_reconciliation_job (
    id UUID PRIMARY KEY,
    service_id UUID NOT NULL,
    indexed_commit_id UUID NOT NULL,
    generation BIGINT NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'PENDING',
    attempt_count INTEGER NOT NULL DEFAULT 0,
    available_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    claim_at TIMESTAMPTZ,
    heartbeat_at TIMESTAMPTZ,
    finished_at TIMESTAMPTZ,
    last_error TEXT,
    reason VARCHAR(160) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_architecture_reconciliation_job_service
        FOREIGN KEY (service_id) REFERENCES registered_service (id) ON DELETE CASCADE,
    CONSTRAINT fk_architecture_reconciliation_job_commit
        FOREIGN KEY (indexed_commit_id) REFERENCES indexed_commit (id) ON DELETE CASCADE,
    CONSTRAINT uq_architecture_reconciliation_job_generation UNIQUE (service_id, generation),
    CONSTRAINT ck_architecture_reconciliation_job_generation CHECK (generation > 0),
    CONSTRAINT ck_architecture_reconciliation_job_status
        CHECK (status IN ('PENDING', 'RUNNING', 'RETRY', 'COMPLETED', 'SUPERSEDED', 'FAILED')),
    CONSTRAINT ck_architecture_reconciliation_job_attempts CHECK (attempt_count >= 0),
    CONSTRAINT ck_architecture_reconciliation_job_claim
        CHECK (status <> 'RUNNING' OR (claim_at IS NOT NULL AND heartbeat_at IS NOT NULL)),
    CONSTRAINT ck_architecture_reconciliation_job_finished
        CHECK (status NOT IN ('COMPLETED', 'SUPERSEDED', 'FAILED') OR finished_at IS NOT NULL),
    CONSTRAINT ck_architecture_reconciliation_job_error
        CHECK (status NOT IN ('RETRY', 'FAILED', 'SUPERSEDED')
            OR (last_error IS NOT NULL AND btrim(last_error) <> '')),
    CONSTRAINT ck_architecture_reconciliation_job_reason CHECK (btrim(reason) <> '')
);

CREATE INDEX idx_architecture_reconciliation_job_claim
    ON architecture_reconciliation_job (available_at, created_at)
    WHERE status IN ('PENDING', 'RETRY');

CREATE INDEX idx_architecture_reconciliation_job_lease
    ON architecture_reconciliation_job (heartbeat_at)
    WHERE status = 'RUNNING';

CREATE INDEX idx_service_resource_interaction_service_generation
    ON service_resource_interaction (service_id, generation, status, confidence);

CREATE INDEX idx_service_resource_interaction_resource
    ON service_resource_interaction (resource_id, interaction_type);

CREATE INDEX idx_service_resource_interaction_evidence_role
    ON service_resource_interaction_evidence (interaction_id, support_role, evidence_id);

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
  AND frontier.completed_generation = interaction.generation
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

INSERT INTO architecture_projection_frontier (
    service_id,
    indexed_commit_id,
    status,
    analysis_contract_version,
    resolver_set_version,
    updated_at
)
SELECT catalog.service_id,
       indexed.id,
       'REINDEX_REQUIRED',
       NULL,
       NULL,
       CURRENT_TIMESTAMP
FROM service_catalog_entry catalog
LEFT JOIN indexed_commit indexed
  ON indexed.service_id = catalog.service_id
 AND indexed.branch_id = catalog.indexed_branch_id
 AND indexed.commit_sha = catalog.last_indexed_commit
WHERE catalog.last_indexing_status = 'SUCCEEDED'
ON CONFLICT (service_id) DO NOTHING;

COMMENT ON TABLE canonical_architecture_resource IS
    'Repository-agnostic resources shared by service interactions. Resource kinds are open values supplied by capability adapters.';

COMMENT ON VIEW active_service_resource_interaction IS
    'Confirmed or diagnostic service-resource interactions whose projection, commit, contract, and required provenance are current.';
