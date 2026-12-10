DO $$
DECLARE
    resource uuid := gen_random_uuid();
    edge uuid;
    service record;
    dir text;
BEGIN
    INSERT INTO canonical_architecture_resource(id, resource_kind, namespace_key, canonical_key, display_name)
        VALUES(resource, 'EVENT', 'test', 'resource.changed', 'resource.changed');
    FOR service IN SELECT s.id, s.display_name, ic.id AS revision, e.id AS evidence
                   FROM registered_service s JOIN indexed_commit ic ON ic.service_id=s.id
                   JOIN evidence e ON e.service_id=s.id LOOP
        dir := CASE service.display_name WHEN 'source-service' THEN 'SERVICE_TO_RESOURCE' ELSE 'RESOURCE_TO_SERVICE' END;
        edge := gen_random_uuid();
        INSERT INTO architecture_projection_frontier(service_id, indexed_commit_id, status, analysis_contract_version,
                resolver_set_version, completed_at)
            SELECT service.id, service.revision, 'READY', analysis_contract_version, resolver_set_version, now()
            FROM architecture_projection_contract;
        INSERT INTO service_resource_interaction(id, service_id, indexed_commit_id, resource_id, interaction_type,
                status, confidence, stable_key, generation, resolver_name, resolver_version, required_evidence_roles, attributes)
            VALUES(edge, service.id, service.revision, resource, 'INTERACTS', 'CONFIRMED', 1, 'edge', 1,
                   'fixture', '1', ARRAY['SOURCE'], jsonb_build_object('direction',dir));
        INSERT INTO service_resource_interaction_evidence VALUES(edge, service.evidence, 'SOURCE', now());
    END LOOP;
END $$;
