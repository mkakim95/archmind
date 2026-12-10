-- Two services use identically named resources in opposite directions.
DO $$
DECLARE
    s uuid; repo uuid; branch uuid; revision uuid; ic uuid; f uuid; e uuid;
    actor uuid; n uuid; edge uuid; name text; kind text; role text; label text;
    i integer; j integer; sha text := repeat('a', 40);
BEGIN
    FOR i IN 1..2 LOOP
        name := (ARRAY['source-service','consumer-service'])[i];
        s := gen_random_uuid(); repo := gen_random_uuid(); branch := gen_random_uuid();
        revision := gen_random_uuid(); ic := gen_random_uuid(); f := gen_random_uuid();
        e := gen_random_uuid(); actor := gen_random_uuid();
        INSERT INTO registered_service(id, stable_key, display_name) VALUES (s, name, name);
        INSERT INTO source_repository(id, service_id, stable_key, display_name, provider, remote_uri)
            VALUES (repo, s, name, name, 'GITHUB', 'https://github.example/team/' || name);
        INSERT INTO repository_branch(id, repository_id, name) VALUES (branch, repo, 'main');
        INSERT INTO repository_commit(id, repository_id, commit_sha) VALUES (revision, repo, sha);
        INSERT INTO indexed_commit(id, service_id, repository_id, branch_id, commit_id, commit_sha, status, completed_at)
            VALUES (ic, s, repo, branch, revision, sha, 'SUCCEEDED', now());
        INSERT INTO service_catalog_entry(service_id, repository_id, indexed_branch_id, provider,
                provider_project_id, last_indexed_commit, last_indexing_status)
            VALUES (s, repo, branch, 'GITHUB', i, sha, 'SUCCEEDED');
        INSERT INTO indexed_file(id, indexed_commit_id, service_id, repository_id, commit_sha, path, content_hash, indexed_at)
            VALUES (f, ic, s, repo, sha, 'src/example.sql', repeat('b',64), now());
        INSERT INTO evidence(id, service_id, indexed_file_id, repository_id, file_path, start_line, end_line,
                commit_sha, analyzer_name, analyzer_version, confidence, fingerprint)
            VALUES (e, s, f, repo, 'src/example.sql', 4, 8, sha, 'fixture', '1', 1, repeat('c',64));
        INSERT INTO architecture_node(id, service_id, node_type, stable_key, display_name)
            VALUES (actor, s, 'CODE_SYMBOL', 'handler', 'handle');
        INSERT INTO architecture_node_evidence(service_id, node_id, evidence_id) VALUES (s, actor, e);
        FOR j IN 1..30 LOOP
            kind := CASE j WHEN 1 THEN 'API_ENDPOINT' WHEN 2 THEN 'DATABASE_TABLE' ELSE 'KAFKA_TOPIC' END;
            label := CASE j WHEN 1 THEN 'GET /api/resources' WHEN 2 THEN 'resource_items'
                            WHEN 3 THEN 'resource.changed' ELSE 'resource.changed.' || j END;
            role := CASE j WHEN 1 THEN 'EXPOSES_API' WHEN 2 THEN (ARRAY['WRITES_TABLE','READS_TABLE'])[i]
                           ELSE (ARRAY['PRODUCES_EVENT','CONSUMES_EVENT'])[i] END;
            n := gen_random_uuid(); edge := gen_random_uuid();
            INSERT INTO architecture_node(id, service_id, node_type, stable_key, display_name)
                VALUES (n, s, kind, label, label);
            INSERT INTO architecture_node_evidence(service_id, node_id, evidence_id) VALUES (s, n, e);
            INSERT INTO architecture_relation(id, service_id, source_node_id, target_node_id, relation_type, stable_key)
                VALUES (edge, s, actor, n, role, label);
            INSERT INTO architecture_relation_evidence(service_id, relation_id, evidence_id) VALUES (s, edge, e);
        END LOOP;
    END LOOP;
END $$;
