package kz.kazdream.archmind.linking.infrastructure.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.UnaryOperator;
import kz.kazdream.archmind.linking.domain.LinkingEvidence;
import kz.kazdream.archmind.linking.domain.LinkingFacts;
import kz.kazdream.archmind.linking.domain.LinkingNode;
import kz.kazdream.archmind.linking.domain.LinkingNodeIdentity;
import kz.kazdream.archmind.linking.domain.LinkingRelation;
import kz.kazdream.archmind.linking.domain.LinkingRelationIdentity;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Reads stored architecture facts as rows and assembles them at the detail the
 * caller asked for.
 *
 * <p>Evidence is read by owner identifier instead of joined into the fact query,
 * so a fact with many sources is materialized once rather than once per source,
 * and so a fact read as an identity costs no evidence at all.
 */
final class LinkingFactReader {

    /** Keeps an identifier lookup below the driver's bind parameter ceiling. */
    static final int ID_BATCH_SIZE = 1_000;

    /** Restricts every fact to a service whose latest indexing run succeeded. */
    static final String PUBLISHED_SERVICE = """
            EXISTS (
                          SELECT 1
                          FROM registered_service service
                          JOIN service_catalog_entry catalog ON catalog.service_id = service.id AND NOT catalog.deployment_only
                          WHERE service.id = %s
                            AND service.status = 'ACTIVE'
                            AND catalog.last_indexing_status = 'SUCCEEDED'
                      )""";

    private static final String NODE_SQL = """
            SELECT node.id,
                   node.service_id,
                   node.node_type,
                   node.stable_key,
                   node.display_name,
                   node.attributes::text AS attributes
            FROM supported_architecture_node node
            WHERE %s
              AND (%s)
            ORDER BY node.id
            """;

    private static final String RELATION_SQL = """
            SELECT relation.id,
                   relation.service_id,
                   relation.source_node_id,
                   relation.target_node_id,
                   relation.relation_type,
                   relation.attributes::text AS attributes
            FROM supported_architecture_relation relation
            WHERE %s
              AND (%s)
            ORDER BY relation.id
            """;

    private static final String NODE_EVIDENCE_SQL = evidenceSql(
            "architecture_node_evidence", "node_id");

    private static final String RELATION_EVIDENCE_SQL = evidenceSql(
            "architecture_relation_evidence", "relation_id");

    private final JdbcClient jdbc;
    private final ObjectMapper objectMapper;

    LinkingFactReader(JdbcClient jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    List<NodeRow> nodes(String predicate, UnaryOperator<JdbcClient.StatementSpec> binder) {
        String sql = NODE_SQL.formatted(
                PUBLISHED_SERVICE.formatted("node.service_id"), predicate);
        return binder.apply(jdbc.sql(sql))
                .query((rs, rowNumber) -> new NodeRow(
                        rs.getObject("id", UUID.class),
                        rs.getObject("service_id", UUID.class),
                        rs.getString("node_type"),
                        rs.getString("stable_key"),
                        rs.getString("display_name"),
                        attributes(rs.getString("attributes"))))
                .list();
    }

    List<RelationRow> relations(String predicate, UnaryOperator<JdbcClient.StatementSpec> binder) {
        String sql = RELATION_SQL.formatted(
                PUBLISHED_SERVICE.formatted("relation.service_id"), predicate);
        return binder.apply(jdbc.sql(sql))
                .query((rs, rowNumber) -> new RelationRow(
                        rs.getObject("id", UUID.class),
                        rs.getObject("service_id", UUID.class),
                        rs.getObject("source_node_id", UUID.class),
                        rs.getObject("target_node_id", UUID.class),
                        rs.getString("relation_type"),
                        attributes(rs.getString("attributes"))))
                .list();
    }

    /**
     * Materializes rows read in full together with their evidence, and rows read
     * as an index without any.
     */
    LinkingFacts assemble(
            List<NodeRow> fullNodes,
            List<NodeRow> indexNodes,
            List<RelationRow> fullRelations,
            List<RelationRow> indexRelations) {
        Map<UUID, List<LinkingEvidence>> nodeEvidence = evidence(
                NODE_EVIDENCE_SQL, fullNodes.stream().map(NodeRow::id).toList());
        Map<UUID, List<LinkingEvidence>> relationEvidence = evidence(
                RELATION_EVIDENCE_SQL, fullRelations.stream().map(RelationRow::id).toList());
        return new LinkingFacts(
                fullNodes.stream()
                        .map(row -> new LinkingNode(
                                row.id(), row.serviceId(), row.type(), row.stableKey(),
                                row.displayName(), row.attributes(),
                                nodeEvidence.getOrDefault(row.id(), List.of())))
                        .toList(),
                fullRelations.stream()
                        .map(row -> new LinkingRelation(
                                row.id(), row.serviceId(), row.sourceNodeId(), row.targetNodeId(),
                                row.type(), row.attributes(),
                                relationEvidence.getOrDefault(row.id(), List.of())))
                        .toList(),
                indexNodes.stream()
                        .map(row -> new LinkingNodeIdentity(
                                row.id(), row.serviceId(), row.type(), row.stableKey(),
                                row.displayName(), row.attributes()))
                        .toList(),
                indexRelations.stream()
                        .map(row -> new LinkingRelationIdentity(
                                row.id(), row.serviceId(), row.sourceNodeId(), row.targetNodeId(),
                                row.type(), row.attributes()))
                        .toList());
    }

    private Map<UUID, List<LinkingEvidence>> evidence(String sql, List<UUID> ownerIds) {
        if (ownerIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, List<LinkingEvidence>> evidence = new LinkedHashMap<>();
        RepositoryOrigins origins = new RepositoryOrigins();
        for (int start = 0; start < ownerIds.size(); start += ID_BATCH_SIZE) {
            List<UUID> batch =
                    ownerIds.subList(start, Math.min(start + ID_BATCH_SIZE, ownerIds.size()));
            jdbc.sql(sql)
                    .param("ownerIds", batch)
                    .query((rs, rowNumber) -> new OwnedEvidence(
                            rs.getObject("owner_id", UUID.class), evidence(rs, origins)))
                    .list()
                    .forEach(row -> evidence
                            .computeIfAbsent(row.ownerId(), ignored -> new ArrayList<>())
                            .add(row.evidence()));
        }
        evidence.replaceAll((ownerId, sources) -> List.copyOf(sources));
        return evidence;
    }

    private Map<String, Object> attributes(String json) {
        try {
            return objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {});
        } catch (JacksonException exception) {
            throw new IllegalStateException("stored architecture fact attributes are invalid", exception);
        }
    }

    private static LinkingEvidence evidence(ResultSet rs, RepositoryOrigins origins)
            throws SQLException {
        RepositoryOrigin origin = origins.of(rs);
        return new LinkingEvidence(
                rs.getObject("evidence_id", UUID.class),
                rs.getObject("service_id", UUID.class),
                origin.id(),
                origin.name(),
                origin.provider(),
                origin.remoteUri(),
                rs.getString("file_path"),
                rs.getInt("start_line"),
                rs.getInt("end_line"),
                rs.getString("commit_sha"),
                rs.getString("analyzer_name"),
                rs.getString("analyzer_version"),
                rs.getDouble("confidence"));
    }

    private static String evidenceSql(String supportTable, String ownerColumn) {
        return """
                SELECT support.%s AS owner_id,
                       evidence.id AS evidence_id,
                       evidence.service_id,
                       evidence.repository_id,
                       repository.display_name AS repository_name,
                       repository.provider,
                       repository.remote_uri,
                       evidence.file_path,
                       evidence.start_line,
                       evidence.end_line,
                       evidence.commit_sha,
                       evidence.analyzer_name,
                       evidence.analyzer_version,
                       evidence.confidence
                FROM %s support
                JOIN active_evidence evidence ON evidence.id = support.evidence_id
                JOIN source_repository repository ON repository.id = evidence.repository_id
                WHERE support.%s IN (:ownerIds)
                ORDER BY support.%s, evidence.file_path, evidence.start_line, evidence.id
                """.formatted(ownerColumn, supportTable, ownerColumn, ownerColumn);
    }

    /**
     * Shares one instance of a repository's identity across every evidence row it
     * supports, so a repository name and remote address are held once per load
     * rather than once per source range.
     */
    private static final class RepositoryOrigins {

        private final Map<UUID, RepositoryOrigin> origins = new HashMap<>();

        private RepositoryOrigin of(ResultSet rs) throws SQLException {
            UUID repositoryId = rs.getObject("repository_id", UUID.class);
            RepositoryOrigin known = origins.get(repositoryId);
            if (known != null) {
                return known;
            }
            RepositoryOrigin origin = new RepositoryOrigin(
                    repositoryId,
                    rs.getString("repository_name"),
                    rs.getString("provider"),
                    rs.getString("remote_uri"));
            origins.put(repositoryId, origin);
            return origin;
        }
    }

    private record RepositoryOrigin(UUID id, String name, String provider, String remoteUri) {}

    private record OwnedEvidence(UUID ownerId, LinkingEvidence evidence) {}

    record NodeRow(
            UUID id,
            UUID serviceId,
            String type,
            String stableKey,
            String displayName,
            Map<String, Object> attributes) {}

    record RelationRow(
            UUID id,
            UUID serviceId,
            UUID sourceNodeId,
            UUID targetNodeId,
            String type,
            Map<String, Object> attributes) {}
}
