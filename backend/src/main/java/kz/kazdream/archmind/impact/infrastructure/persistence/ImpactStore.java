package kz.kazdream.archmind.impact.infrastructure.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.impact.application.ImpactReadPort;
import kz.kazdream.archmind.impact.domain.ImpactGraph;
import kz.kazdream.archmind.impact.domain.ImpactRules;
import kz.kazdream.archmind.indexing.application.AnalyzerPipeline;
import kz.kazdream.archmind.linking.domain.StableHash;
import kz.kazdream.archmind.source.application.port.in.SourceLinkPort;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class ImpactStore implements ImpactReadPort {
    // HTTP interactions may require evidence owned by a second service.
    private static final String SCOPED_INTERACTION = """
            i.service_id = ANY(CAST(:scope AS uuid[]))
            AND NOT EXISTS (
                SELECT 1 FROM unnest(i.required_evidence_roles) role(name)
                WHERE NOT EXISTS (
                    SELECT 1 FROM service_resource_interaction_evidence support
                    JOIN active_evidence e ON e.id = support.evidence_id
                    WHERE support.interaction_id = i.id AND support.support_role = role.name
                      AND e.service_id = ANY(CAST(:scope AS uuid[]))
                )
            )
            """;

    private static final String CURRENT_FILES = """
            SELECT f.service_id,f.id,f.content_hash,f.parser_version,f.xmin AS xmin_marker FROM indexed_file f
            JOIN indexed_commit ic ON ic.id=f.indexed_commit_id
            JOIN service_catalog_entry c ON c.service_id=f.service_id
                AND c.repository_id=f.repository_id AND c.indexed_branch_id=ic.branch_id
            WHERE f.service_id=ANY(CAST(:scope AS uuid[])) AND f.retired_at IS NULL AND f.status='INDEXED'
            """;

    private static final String RESOURCE_FIELDS = "r.id AS resource_id, r.resource_kind, r.namespace_key, r.display_name";

    private final JdbcClient jdbc;
    private final SourceLinkPort links;
    private final AnalyzerPipeline analyzers;
    private final List<ImpactRules.NameMatchRule> nameMatchRules;

    public ImpactStore(JdbcClient jdbc, SourceLinkPort links, List<ImpactRules> rules, AnalyzerPipeline analyzers) {
        this.jdbc = jdbc;
        this.links = links;
        this.analyzers = analyzers;
        this.nameMatchRules = rules.stream().flatMap(rule -> rule.nameMatchRules().stream()).distinct().toList();
    }

    @Override
    public Map<UUID, String> activeServices() {
        var result = new LinkedHashMap<UUID, String>();
        jdbc.sql("""
                SELECT s.id, s.display_name FROM registered_service s
                JOIN service_catalog_entry c ON c.service_id=s.id AND NOT c.deployment_only
                WHERE s.status='ACTIVE' ORDER BY s.display_name, s.id
                """).query((rs, n) -> Map.entry(rs.getObject("id", UUID.class), rs.getString("display_name")))
                .list().forEach(entry -> result.put(entry.getKey(), entry.getValue()));
        return result;
    }

    @Override
    public Optional<Resource> resource(UUID id, Set<UUID> scope) {
        // The anchor may outlive its READY state during reconciliation. Only its identity is read here.
        return jdbc.sql("""
                SELECT %s FROM canonical_architecture_resource r
                WHERE r.id=:id AND EXISTS (
                    SELECT 1 FROM service_resource_interaction i
                    JOIN registered_service s ON s.id=i.service_id AND s.status='ACTIVE'
                    JOIN service_catalog_entry c ON c.service_id=s.id AND NOT c.deployment_only
                    JOIN indexed_commit ic ON ic.id=i.indexed_commit_id AND ic.branch_id=c.indexed_branch_id
                    WHERE i.resource_id=r.id AND i.status='CONFIRMED' AND i.service_id=ANY(CAST(:scope AS uuid[]))
                )
                """.formatted(RESOURCE_FIELDS)).param("id", id).param("scope", ids(scope))
                .query((rs, n) -> resource(rs)).optional();
    }

    @Override
    public List<Resource> resolve(UUID serviceId, Collection<UUID> factIds) {
        return jdbc.sql("""
                WITH card_fact AS (
                    SELECT id, 'NODE' AS kind FROM supported_architecture_node
                    WHERE service_id=:service AND id = ANY(CAST(:facts AS uuid[]))
                    UNION ALL
                    SELECT id, 'RELATION' AS kind FROM supported_architecture_relation
                    WHERE service_id=:service AND id = ANY(CAST(:facts AS uuid[]))
                )
                SELECT DISTINCT %s FROM card_fact f
                JOIN service_resource_interaction_fact support ON support.fact_id=f.id AND support.fact_kind=f.kind
                JOIN active_service_resource_interaction i ON i.id=support.interaction_id AND i.service_id=:service
                JOIN canonical_architecture_resource r ON r.id=i.resource_id
                WHERE i.status='CONFIRMED'
                ORDER BY r.display_name,r.namespace_key,r.id
                """.formatted(RESOURCE_FIELDS)).param("service", serviceId).param("facts", ids(factIds))
                .query((rs, n) -> resource(rs)).list();
    }

    @Override
    public Set<UUID> unsupportedServices(Set<UUID> readyIds) {
        return Set.copyOf(jdbc.sql("""
                WITH files AS (%s), versions AS (
                    SELECT service_id, array_agg(DISTINCT parser_version) AS parsers
                    FROM files GROUP BY service_id
                )
                SELECT c.service_id, v.parsers
                FROM service_catalog_entry c LEFT JOIN versions v ON v.service_id=c.service_id
                WHERE c.service_id=ANY(CAST(:scope AS uuid[])) AND (v.service_id IS NOT NULL OR EXISTS (
                    SELECT 1 FROM indexed_commit ic JOIN indexing_job j ON j.indexed_commit_id=ic.id
                    WHERE ic.service_id=c.service_id AND ic.branch_id=c.indexed_branch_id
                      AND ic.commit_sha=c.last_indexed_commit AND j.job_type='FULL' AND j.status='COMPLETED'
                      AND j.failed_files=0 AND j.excluded_files=0 AND j.total_files=j.deleted_files
                ))
                """.formatted(CURRENT_FILES)).param("scope", ids(readyIds)).query((rs, n) -> {
                    var parsers = rs.getArray("parsers");
                    boolean unsupported = parsers == null || Arrays.stream((String[]) parsers.getArray())
                            .allMatch(analyzers::knownWithoutArchitectureFacts);
                    return Map.entry(rs.getObject("service_id", UUID.class), unsupported);
                }).list().stream().filter(Map.Entry::getValue).map(Map.Entry::getKey).toList());
    }

    @Override
    public List<ImpactGraph.Edge> edges(Set<UUID> scope) {
        return jdbc.sql("""
                SELECT i.id,i.service_id,i.resource_id,i.interaction_type
                FROM active_service_resource_interaction i
                WHERE i.status='CONFIRMED' AND %s
                ORDER BY i.id
                """.formatted(SCOPED_INTERACTION)).param("scope", ids(scope)).query((rs, n) ->
                new ImpactGraph.Edge(rs.getObject("id", UUID.class), rs.getObject("service_id", UUID.class),
                        rs.getObject("resource_id", UUID.class), rs.getString("interaction_type"))).list();
    }

    @Override
    public Map<UUID, Step> steps(Set<UUID> interactionIds, Set<UUID> scope) {
        if (interactionIds.isEmpty()) {
            return Map.of();
        }
        return loadSteps("""
                i.id = ANY(CAST(:ids AS uuid[])) AND i.status='CONFIRMED'
                """, Map.of("ids", ids(interactionIds)), scope);
    }

    @Override
    public List<NameMatch> nameMatches(UUID resourceId, Set<UUID> scope) {
        var evidence = new LinkedHashMap<UUID, Set<Evidence>>();
        var names = new LinkedHashMap<UUID, String>();
        for (var rule : nameMatchRules) {
            var matching = loadSteps("""
                i.status='PROBABLE' AND i.interaction_type=:subscription AND r.resource_kind=:kind
                AND r.namespace_key=concat(:unknown, i.service_id)
                AND EXISTS (
                    SELECT 1 FROM canonical_architecture_resource anchor
                    WHERE anchor.id=:anchor AND anchor.resource_kind=r.resource_kind
                      AND anchor.canonical_key=r.canonical_key AND NOT starts_with(anchor.namespace_key,:unknown)
                )
                """, Map.of("subscription", rule.interactionType(), "kind", rule.resourceKind(),
                    "unknown", rule.serviceNamespacePrefix(), "anchor", resourceId), scope);
            matching.values().forEach(step -> {
                names.put(step.serviceId(), step.serviceName());
                evidence.computeIfAbsent(step.serviceId(), key -> new LinkedHashSet<>()).addAll(step.evidence());
            });
        }
        return names.entrySet().stream()
                .map(e -> new NameMatch(e.getKey(), e.getValue(), List.copyOf(evidence.get(e.getKey())))).toList();
    }

    private Map<UUID, Step> loadSteps(String predicate, Map<String, Object> parameters, Set<UUID> scope) {
        var rows = jdbc.sql("""
                SELECT i.id, i.service_id, s.display_name AS service_name, i.interaction_type, %s,
                       e.repository_id, p.display_name AS repository_name, p.provider, p.remote_uri,
                       e.commit_sha, e.file_path, e.start_line, e.end_line
                FROM active_service_resource_interaction i
                JOIN registered_service s ON s.id=i.service_id
                JOIN canonical_architecture_resource r ON r.id=i.resource_id
                JOIN service_resource_interaction_evidence support ON support.interaction_id=i.id
                JOIN active_evidence e ON e.id=support.evidence_id AND e.service_id=ANY(CAST(:scope AS uuid[]))
                JOIN source_repository p ON p.id=e.repository_id
                WHERE (%s) AND %s
                ORDER BY s.display_name,s.id,i.id,p.id,e.file_path,e.start_line,e.end_line,e.id
                """.formatted(RESOURCE_FIELDS, predicate, SCOPED_INTERACTION)).params(parameters).param("scope", ids(scope))
                .query((rs, n) -> new Step(rs.getObject("id", UUID.class), rs.getObject("service_id", UUID.class),
                        rs.getString("service_name"), resource(rs), rs.getString("interaction_type"), List.of(evidence(rs)))).list();
        var result = new LinkedHashMap<UUID, Step>();
        var grouped = new LinkedHashMap<UUID, Set<Evidence>>();
        for (Step row : rows) {
            result.putIfAbsent(row.interactionId(), row);
            grouped.computeIfAbsent(row.interactionId(), key -> new LinkedHashSet<>()).addAll(row.evidence());
        }
        result.replaceAll((id, first) -> new Step(id, first.serviceId(), first.serviceName(), first.resource(),
                first.interactionType(), List.copyOf(grouped.get(id))));
        return result;
    }

    @Override
    public String revision(Set<UUID> scope) {
        // The content hash includes resources and supports. Files can retire before a new projection is published.
        var rows = jdbc.sql("""
                WITH files AS (%s), versions AS (
                    SELECT service_id, count(*) AS file_count,
                        bit_xor(hashtextextended(row(id, content_hash, parser_version, xmin_marker)::text, 0)) AS file_version
                    FROM files GROUP BY service_id
                )
                SELECT jsonb_build_array(s.id,s.display_name,s.status,c.indexed_branch_id,c.last_indexed_commit,c.last_indexing_status,
                        c.publication_generation,p.display_name,p.remote_uri,p.provider,f.status,f.indexed_commit_id,f.projection_content_hash,
                        f.completed_generation,f.requested_generation,contract.analysis_contract_version,contract.resolver_set_version,
                        files.file_count,files.file_version)::text AS version
                FROM registered_service s JOIN service_catalog_entry c ON c.service_id=s.id AND NOT c.deployment_only
                JOIN source_repository p ON p.id=c.repository_id
                LEFT JOIN architecture_projection_frontier f ON f.service_id=s.id
                CROSS JOIN architecture_projection_contract contract
                LEFT JOIN versions files ON files.service_id=s.id
                WHERE s.id=ANY(CAST(:scope AS uuid[])) ORDER BY s.id
                """.formatted(CURRENT_FILES)).param("scope", ids(scope)).query(String.class).list();
        return StableHash.sha256(String.join("\n", rows));
    }

    private Evidence evidence(ResultSet rs) throws SQLException {
        String sha = rs.getString("commit_sha");
        String path = rs.getString("file_path");
        Integer start = rs.getObject("start_line", Integer.class);
        Integer end = rs.getObject("end_line", Integer.class);
        String url = links.create(SourceProvider.valueOf(rs.getString("provider")), rs.getString("remote_uri"), sha, path, start, end);
        return new Evidence(rs.getObject("repository_id", UUID.class), rs.getString("repository_name"), sha, path, start, end, url);
    }

    private static Resource resource(ResultSet rs) throws SQLException {
        return new Resource(rs.getObject("resource_id", UUID.class), rs.getString("resource_kind"),
                rs.getString("namespace_key"), rs.getString("display_name"));
    }

    private static UUID[] ids(Collection<UUID> ids) {
        return ids.toArray(UUID[]::new);
    }
}
