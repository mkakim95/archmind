package kz.kazdream.archmind.indexing.infrastructure.persistence;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import kz.kazdream.archmind.indexing.application.port.out.IndexingAnalysisContextStore;
import kz.kazdream.archmind.indexing.domain.analysis.AnalysisContribution;
import kz.kazdream.archmind.indexing.domain.analysis.AnalysisInput;
import kz.kazdream.archmind.indexing.domain.analysis.AnalysisInput.Origin;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedNode;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedRelation;
import kz.kazdream.archmind.indexing.domain.analysis.ContentDigest;
import kz.kazdream.archmind.indexing.domain.analysis.FileAnalysisResult;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Repository
public class JdbcIndexingAnalysisContextStore implements IndexingAnalysisContextStore {

    private static final ObjectMapper JSON = new ObjectMapper();
    private final JdbcClient jdbc;

    public JdbcIndexingAnalysisContextStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean deploymentOnly(UUID repositoryId) {
        return jdbc.sql("SELECT deployment_only FROM service_catalog_entry WHERE repository_id = ?")
                .param(repositoryId).query(Boolean.class).single();
    }

    @Override
    public boolean requiresReconstruction(UUID repositoryId, String signature) {
        return jdbc.sql("""
                SELECT NOT EXISTS (
                    SELECT FROM indexed_file WHERE repository_id = :repo AND retired_at IS NULL
                ) OR EXISTS (
                    SELECT FROM indexed_file f LEFT JOIN analysis_context c ON c.indexed_file_id = f.id
                    WHERE f.repository_id = :repo AND f.retired_at IS NULL AND c.signature IS DISTINCT FROM :signature
                )
                """).param("repo", repositoryId).param("signature", signature).query(Boolean.class).single();
    }

    @Override
    public RepositoryAnalysisContext loadAnalysisContext(UUID repositoryId, Set<String> excludedPaths) {
        var declarations = new ArrayList<AnalysisContribution>();
        jdbc.sql("""
                SELECT f.path, c.declarations
                FROM indexed_file f JOIN analysis_context c ON c.indexed_file_id = f.id
                WHERE f.repository_id = :repo AND f.retired_at IS NULL AND c.declarations <> '[]'::jsonb
                ORDER BY f.path
                """).param("repo", repositoryId).query(rs -> {
                    if (!excludedPaths.contains(rs.getString("path"))) {
                        declarations.addAll(Arrays.asList(JSON.readValue(
                                rs.getString("declarations"), AnalysisContribution[].class)));
                    }
                });
        return RepositoryAnalysisContext.declarations(declarations);
    }

    @Override
    public Set<String> dependents(UUID repositoryId, Set<String> affectedPaths, RepositoryAnalysisContext merged) {
        // Compare actual lookups, not facts: a missing key has no source row to join.
        Map<AnalysisInput.Key, Set<String>> consumers = new HashMap<>();
        Map<AnalysisInput.Key, String> signatures = new HashMap<>();
        var changed = new LinkedHashSet<AnalysisInput.Key>();
        jdbc.sql("""
                SELECT f.path, i.namespace, i.input_key, i.signature
                FROM analysis_input i JOIN indexed_file f ON f.id = i.indexed_file_id
                WHERE i.repository_id = :repo AND f.retired_at IS NULL
                """).param("repo", repositoryId).query(rs -> {
                    var key = new AnalysisInput.Key(rs.getString("namespace"), rs.getString("input_key"));
                    String current = signatures.computeIfAbsent(key,
                            k -> merged.input(k.namespace(), k.key()).signature());
                    if (!current.equals(rs.getString("signature"))) {
                        changed.add(key);
                    }
                    consumers.computeIfAbsent(key, ignored -> new LinkedHashSet<>()).add(rs.getString("path"));
                });

        // Follow consumers that are themselves contributors, visiting each key and path once.
        var queue = new ArrayDeque<>(changed);
        var refresh = new LinkedHashSet<String>();
        while (!queue.isEmpty()) {
            for (String path : consumers.get(queue.removeFirst())) {
                if (!affectedPaths.contains(path) && refresh.add(path)) {
                    merged.contributions(path).stream().map(AnalysisContribution::id)
                            .filter(consumers::containsKey).filter(changed::add).forEach(queue::addLast);
                }
            }
        }
        return Set.copyOf(refresh);
    }

    @Override
    @Transactional
    public void replace(UUID indexedFileId, UUID repositoryId, FileAnalysisResult analysis, String signature) {
        var supports = Stream.concat(analysis.nodes().stream().map(AnalyzedNode::evidence),
                        analysis.relations().stream().map(AnalyzedRelation::evidence))
                .distinct().flatMap(evidence -> evidence.origins().stream()
                        .map(origin -> new Support(evidence.fingerprint(), origin,
                                ContentDigest.sha256(indexedFileId + evidence.fingerprint() + JSON.writeValueAsString(origin)))))
                .distinct().toList();
        // Same-SHA refresh may reuse indexed_file.id. Replace its full prior dependency set.
        jdbc.sql("DELETE FROM analysis_context WHERE indexed_file_id = :file")
                .param("file", indexedFileId).update();
        jdbc.sql("""
                WITH saved AS (
                    INSERT INTO analysis_context(indexed_file_id, signature, declarations, supports)
                    VALUES (:file, :signature, CAST(:declarations AS jsonb), CAST(:supports AS jsonb))
                    RETURNING indexed_file_id
                )
                INSERT INTO analysis_input(indexed_file_id, repository_id, namespace, input_key, state, signature, origins)
                SELECT saved.indexed_file_id, :repo, i.namespace, i.key, i.state, i.signature, i.origins
                FROM saved CROSS JOIN jsonb_to_recordset(CAST(:inputs AS jsonb))
                    AS i(namespace text, key text, state text, signature text, origins jsonb)
                """).param("file", indexedFileId).param("repo", repositoryId).param("signature", signature)
                .param("declarations", JSON.writeValueAsString(analysis.contributions()))
                .param("supports", JSON.writeValueAsString(supports))
                .param("inputs", JSON.writeValueAsString(analysis.inputs().stream().map(StoredLookup::new).toList()))
                .update();
    }

    @Override
    @Transactional
    public void linkOrigins(UUID repositoryId, Instant at) {
        var timestamp = IndexingPersistenceSupport.databaseTime(at);
        jdbc.sql("""
                UPDATE evidence e SET retired_at = :at
                WHERE e.repository_id = :repo AND e.analysis_owner_id IS NOT NULL AND e.retired_at IS NULL
                  AND NOT EXISTS (
                    SELECT FROM analysis_context c JOIN indexed_file owner ON owner.id = c.indexed_file_id
                    WHERE owner.id = e.analysis_owner_id AND owner.retired_at IS NULL
                      AND c.supports @> jsonb_build_array(jsonb_build_object('fingerprint', e.fingerprint))
                  )
                """).param("repo", repositoryId).param("at", timestamp).update();
        // A contributor can sort after its consumer. Resolve against the final active snapshot
        // only, keeping the original immutable revision of a verified unchanged source.
        jdbc.sql("""
                WITH claims AS (
                    SELECT owner.id AS owner_id, owner.service_id, main.id AS main_id, main.confidence,
                           origin.id AS origin_id, origin.commit_sha, ref.fingerprint, ref.origin
                    FROM indexed_file owner
                    JOIN analysis_context c ON c.indexed_file_id = owner.id
                    CROSS JOIN LATERAL jsonb_to_recordset(c.supports)
                        ref("primaryFingerprint" text, origin jsonb, fingerprint text)
                    JOIN evidence main ON main.indexed_file_id = owner.id
                        AND main.fingerprint = ref."primaryFingerprint" AND main.retired_at IS NULL
                    LEFT JOIN indexed_file origin ON origin.repository_id = owner.repository_id
                        AND origin.path = ref.origin->>'path' AND origin.retired_at IS NULL
                    WHERE owner.repository_id = :repo AND owner.retired_at IS NULL
                      AND (owner.path <> ref.origin->>'path'
                          OR main.start_line <> (ref.origin->>'startLine')::int
                          OR main.end_line <> (ref.origin->>'endLine')::int)
                      AND NOT EXISTS (
                        SELECT FROM evidence e WHERE e.indexed_file_id = origin.id
                            AND e.fingerprint = ref.fingerprint AND e.retired_at IS NULL
                      )
                ), added AS (
                    INSERT INTO evidence(id, service_id, indexed_file_id, repository_id, file_path, commit_sha,
                        start_line, end_line, analyzer_name, analyzer_version, confidence, fingerprint,
                        created_at, analysis_owner_id)
                    SELECT gen_random_uuid(), service_id, origin_id, (origin->>'repositoryId')::uuid,
                        origin->>'path', commit_sha, (origin->>'startLine')::int, (origin->>'endLine')::int,
                        origin->>'analyzerName', origin->>'analyzerVersion', confidence, fingerprint, :at, owner_id
                    FROM claims
                    ON CONFLICT (indexed_file_id, fingerprint) DO UPDATE SET retired_at = NULL
                    RETURNING id, fingerprint
                ), nodes AS (
                    INSERT INTO architecture_node_evidence(service_id, node_id, evidence_id, observed_attributes)
                    SELECT c.service_id, l.node_id, a.id, l.observed_attributes
                    FROM claims c JOIN added a USING (fingerprint)
                    JOIN architecture_node_evidence l ON l.evidence_id = c.main_id
                    ON CONFLICT DO NOTHING
                )
                INSERT INTO architecture_relation_evidence(service_id, relation_id, evidence_id)
                SELECT c.service_id, l.relation_id, a.id
                FROM claims c JOIN added a USING (fingerprint)
                JOIN architecture_relation_evidence l ON l.evidence_id = c.main_id
                ON CONFLICT DO NOTHING
                """).param("repo", repositoryId).param("at", timestamp).update();
    }

    private record Support(String primaryFingerprint, Origin origin, String fingerprint) {}

    private record StoredLookup(String namespace, String key, AnalysisInput.State state,
                                String signature, List<Origin> origins) {
        StoredLookup(AnalysisInput input) {
            this(input.namespace(), input.key(), input.state(), input.signature(), input.origins());
        }
    }
}
