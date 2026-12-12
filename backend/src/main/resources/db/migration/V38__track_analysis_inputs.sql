-- A row with no declarations or inputs is distinct from an unverified pre-upgrade file.
CREATE TABLE analysis_context (
    indexed_file_id uuid PRIMARY KEY REFERENCES indexed_file(id) ON DELETE CASCADE,
    signature text NOT NULL,
    declarations jsonb NOT NULL CHECK (jsonb_typeof(declarations) = 'array'),
    supports jsonb NOT NULL CHECK (jsonb_typeof(supports) = 'array')
);

CREATE TABLE analysis_input (
    indexed_file_id uuid NOT NULL REFERENCES analysis_context(indexed_file_id) ON DELETE CASCADE,
    repository_id uuid NOT NULL,
    namespace text NOT NULL,
    input_key text NOT NULL,
    state text NOT NULL CHECK (state IN ('MISSING','UNRESOLVED','AMBIGUOUS','RESOLVED')),
    signature varchar(64) NOT NULL,
    origins jsonb NOT NULL CHECK (jsonb_typeof(origins) = 'array')
);

-- Arbitrarily long keys cannot go directly into a btree.
CREATE INDEX idx_analysis_input_lookup ON analysis_input(repository_id, namespace, md5(input_key));
CREATE INDEX idx_analysis_input_file ON analysis_input(indexed_file_id);

-- A joint claim is owned by its consuming file, while the ordinary evidence FK
-- still pins each supporting observation to the actual contributing file.
ALTER TABLE evidence ADD COLUMN analysis_owner_id uuid REFERENCES indexed_file(id) ON DELETE CASCADE;
CREATE INDEX idx_evidence_analysis_owner ON evidence (analysis_owner_id) WHERE analysis_owner_id IS NOT NULL;
