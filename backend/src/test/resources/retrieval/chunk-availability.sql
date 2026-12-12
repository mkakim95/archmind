-- One published file. In ordinal order the embeddings are absent, pending, failed and ready.
DO $$
DECLARE
    s uuid := gen_random_uuid();
    repo uuid := gen_random_uuid();
    branch uuid := gen_random_uuid();
    revision uuid := gen_random_uuid();
    ic uuid := gen_random_uuid();
    f uuid := gen_random_uuid();
    sha text := repeat('a', 40);
    chunk uuid; e uuid; excerpt text; digest text;
BEGIN
    INSERT INTO registered_service(id, stable_key, display_name) VALUES (s, 'source-service', 'source-service');
    INSERT INTO source_repository(id, service_id, stable_key, display_name, provider, remote_uri)
        VALUES (repo, s, 'source-service', 'source-service', 'GITHUB', 'https://github.example/team/source-service');
    INSERT INTO repository_branch(id, repository_id, name) VALUES (branch, repo, 'main');
    INSERT INTO repository_commit(id, repository_id, commit_sha) VALUES (revision, repo, sha);
    INSERT INTO indexed_commit(id, service_id, repository_id, branch_id, commit_id, commit_sha, status, completed_at)
        VALUES (ic, s, repo, branch, revision, sha, 'SUCCEEDED', now());
    INSERT INTO service_catalog_entry(service_id, repository_id, indexed_branch_id, provider,
            provider_project_id, last_indexed_commit, last_indexing_status)
        VALUES (s, repo, branch, 'GITHUB', 1, sha, 'SUCCEEDED');
    INSERT INTO indexed_file(id, indexed_commit_id, service_id, repository_id, commit_sha, path, content_hash, indexed_at)
        VALUES (f, ic, s, repo, sha, 'src/example.txt', repeat('b', 64), now());
    FOR i IN 1..4 LOOP
        chunk := gen_random_uuid();
        e := gen_random_uuid();
        excerpt := 'resource ' || i;
        digest := encode(sha256(convert_to(excerpt, 'UTF8')), 'hex');
        INSERT INTO code_chunk(id, service_id, indexed_file_id, stable_key, ordinal, start_line, end_line,
                content, searchable_text, content_hash, parser_name, parser_version, chunker_version)
            VALUES (chunk, s, f, 'chunk-' || i, i - 1, i, i, excerpt, excerpt, digest, 'fixture', '1', '1');
        INSERT INTO evidence(id, service_id, indexed_file_id, repository_id, file_path, start_line, end_line,
                commit_sha, analyzer_name, analyzer_version, confidence, fingerprint)
            VALUES (e, s, f, repo, 'src/example.txt', i, i, sha, 'fixture', '1', 1, digest);
        INSERT INTO code_chunk_evidence(service_id, chunk_id, evidence_id) VALUES (s, chunk, e);
        IF i > 1 THEN
            INSERT INTO chunk_embedding(id, chunk_id, model_identifier, status, source_content_hash,
                    attempt_count, failed_at, last_error, ready_at, embedding)
                VALUES (gen_random_uuid(), chunk, 'nomic-embed-text:v1.5',
                        CASE i WHEN 2 THEN 'PENDING' WHEN 3 THEN 'FAILED' ELSE 'READY' END, digest,
                        CASE WHEN i = 2 THEN 0 ELSE 1 END,
                        CASE WHEN i = 3 THEN now() END, CASE WHEN i = 3 THEN 'timeout' END,
                        CASE WHEN i = 4 THEN now() END,
                        CASE WHEN i = 4 THEN (ARRAY[1] || array_fill(0, ARRAY[767]))::vector END);
        END IF;
    END LOOP;
END $$;
