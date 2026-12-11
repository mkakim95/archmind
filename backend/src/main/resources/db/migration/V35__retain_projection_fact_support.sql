CREATE TABLE service_resource_interaction_fact (
    interaction_id UUID NOT NULL REFERENCES service_resource_interaction(id) ON DELETE CASCADE,
    fact_kind TEXT NOT NULL CHECK (fact_kind IN ('NODE', 'RELATION')),
    fact_id UUID NOT NULL,
    support_role TEXT NOT NULL CHECK (btrim(support_role) <> ''),
    PRIMARY KEY (interaction_id, fact_kind, fact_id, support_role)
);

CREATE INDEX idx_interaction_fact_lookup ON service_resource_interaction_fact (fact_id, interaction_id);
