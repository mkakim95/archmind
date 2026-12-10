CREATE INDEX idx_node_evidence_diagnostic_scope
    ON architecture_node_evidence (service_id)
    WHERE observed_attributes ->> 'analysisStatus' = 'UNSUPPORTED'
       OR observed_attributes ->> 'unresolvedReason' = 'DYNAMIC_TARGET';
