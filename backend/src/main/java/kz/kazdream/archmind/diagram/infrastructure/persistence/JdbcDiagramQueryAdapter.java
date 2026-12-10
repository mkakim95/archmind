package kz.kazdream.archmind.diagram.infrastructure.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.diagram.application.port.out.DiagramQueryPort;
import kz.kazdream.archmind.knowledge.domain.NodeType;
import kz.kazdream.archmind.knowledge.domain.RelationType;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

@Repository
@Transactional(readOnly = true)
public class JdbcDiagramQueryAdapter implements DiagramQueryPort {

    private final JdbcClient jdbc;
    private final ObjectMapper objectMapper;

    public JdbcDiagramQueryAdapter(JdbcClient jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    @Override
    public List<StoredDiagramRelation> findVerifiedRelations(
            Set<UUID> serviceIds,
            Set<RelationType> relationTypes,
            double minimumEvidenceConfidence) {
        if (serviceIds == null || serviceIds.isEmpty()
                || relationTypes == null || relationTypes.isEmpty()) {
            return List.of();
        }
        List<Row> rows = jdbc.sql("""
                        SELECT relation.id AS relation_id,
                               relation.service_id AS relation_service_id,
                               relation.relation_type,
                               source.id AS source_id,
                               source.service_id AS source_service_id,
                               source.node_type AS source_type,
                               source.display_name AS source_label,
                               target.id AS target_id,
                               target.service_id AS target_service_id,
                               target.node_type AS target_type,
                               target.display_name AS target_label,
                               evidence.id AS evidence_id,
                               evidence.repository_id,
                               repository.display_name AS repository_name,
                               repository.provider AS repository_provider,
                               repository.remote_uri AS repository_url,
                               evidence.file_path,
                               evidence.start_line,
                               evidence.end_line,
                               evidence.commit_sha,
                               evidence.analyzer_name,
                               evidence.confidence
                        FROM supported_architecture_relation relation
                        JOIN supported_architecture_node source
                          ON source.id = relation.source_node_id
                        JOIN supported_architecture_node target
                          ON target.id = relation.target_node_id
                        JOIN architecture_relation_evidence link
                          ON link.relation_id = relation.id
                        JOIN active_evidence evidence
                          ON evidence.id = link.evidence_id
                         AND evidence.confidence >= :minimumConfidence
                        JOIN source_repository repository
                          ON repository.id = evidence.repository_id
                        JOIN registered_service source_service
                          ON source_service.id = source.service_id
                         AND source_service.status = 'ACTIVE'
                        JOIN registered_service target_service
                          ON target_service.id = target.service_id
                         AND target_service.status = 'ACTIVE'
                        JOIN service_catalog_entry source_catalog
                          ON source_catalog.service_id = source.service_id
                         AND source_catalog.last_indexing_status = 'SUCCEEDED'
                        JOIN service_catalog_entry target_catalog
                          ON target_catalog.service_id = target.service_id
                         AND target_catalog.last_indexing_status = 'SUCCEEDED'
                        WHERE relation.service_id IN (:serviceIds)
                          AND source.service_id IN (:serviceIds)
                          AND target.service_id IN (:serviceIds)
                          AND relation.relation_type IN (:relationTypes)
                        ORDER BY relation.relation_type,
                                 source.id,
                                 target.id,
                                 relation.id,
                                 evidence.confidence DESC,
                                 evidence.file_path,
                                 evidence.start_line,
                                 evidence.id
                        """)
                .param("minimumConfidence", minimumEvidenceConfidence)
                .param("serviceIds", serviceIds)
                .param("relationTypes", relationTypes.stream().map(Enum::name).toList())
                .query((rs, rowNumber) -> new Row(
                        rs.getObject("relation_id", UUID.class),
                        rs.getObject("relation_service_id", UUID.class),
                        RelationType.valueOf(rs.getString("relation_type")),
                        new StoredDiagramNode(
                                rs.getObject("source_id", UUID.class),
                                rs.getObject("source_service_id", UUID.class),
                                NodeType.valueOf(rs.getString("source_type")),
                                rs.getString("source_label"),
                                Map.of(),
                                List.of()),
                        new StoredDiagramNode(
                                rs.getObject("target_id", UUID.class),
                                rs.getObject("target_service_id", UUID.class),
                                NodeType.valueOf(rs.getString("target_type")),
                                rs.getString("target_label"),
                                Map.of(),
                                List.of()),
                        evidence(rs)))
                .list();

        Set<UUID> nodeIds = new LinkedHashSet<>();
        rows.forEach(row -> {
            nodeIds.add(row.source().id());
            nodeIds.add(row.target().id());
        });
        Map<UUID, Map<String, Object>> nodeAttributes = findNodeAttributes(nodeIds);
        Map<UUID, List<StoredDiagramEvidence>> nodeEvidence = findNodeEvidence(
                nodeIds, minimumEvidenceConfidence);

        Map<UUID, Material> relations = new LinkedHashMap<>();
        for (Row row : rows) {
            Material material = relations.computeIfAbsent(row.relationId(), ignored -> new Material(
                    row.relationId(),
                    row.relationServiceId(),
                    row.relationType(),
                    row.source(),
                    row.target(),
                    new LinkedHashMap<>()));
            material.evidence().putIfAbsent(row.evidence().id(), row.evidence());
        }
        List<StoredDiagramRelation> result = new ArrayList<>();
        relations.values().forEach(material -> result.add(new StoredDiagramRelation(
                material.id(),
                material.serviceId(),
                material.type(),
                withDetails(material.source(), nodeAttributes, nodeEvidence),
                withDetails(material.target(), nodeAttributes, nodeEvidence),
                List.copyOf(material.evidence().values()))));
        return List.copyOf(result);
    }

    private Map<UUID, Map<String, Object>> findNodeAttributes(Set<UUID> nodeIds) {
        if (nodeIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, Map<String, Object>> result = new LinkedHashMap<>();
        jdbc.sql("""
                        SELECT id, attributes::text AS attributes
                        FROM supported_architecture_node
                        WHERE id IN (:nodeIds)
                        ORDER BY id
                        """)
                .param("nodeIds", nodeIds)
                .query((rs, rowNumber) -> Map.entry(
                        rs.getObject("id", UUID.class),
                        attributes(rs.getString("attributes"))))
                .list()
                .forEach(entry -> result.put(entry.getKey(), entry.getValue()));
        return Map.copyOf(result);
    }

    private Map<UUID, List<StoredDiagramEvidence>> findNodeEvidence(
            Set<UUID> nodeIds, double minimumEvidenceConfidence) {
        if (nodeIds.isEmpty()) {
            return Map.of();
        }
        List<NodeEvidenceRow> rows = jdbc.sql("""
                        SELECT link.node_id,
                               evidence.id AS evidence_id,
                               evidence.repository_id,
                               repository.display_name AS repository_name,
                               repository.provider AS repository_provider,
                               repository.remote_uri AS repository_url,
                               evidence.file_path,
                               evidence.start_line,
                               evidence.end_line,
                               evidence.commit_sha,
                               evidence.analyzer_name,
                               evidence.confidence
                        FROM architecture_node_evidence link
                        JOIN active_evidence evidence
                          ON evidence.id = link.evidence_id
                         AND evidence.confidence >= :minimumConfidence
                        JOIN source_repository repository
                          ON repository.id = evidence.repository_id
                        WHERE link.node_id IN (:nodeIds)
                        ORDER BY link.node_id,
                                 evidence.confidence DESC,
                                 evidence.file_path,
                                 evidence.start_line,
                                 evidence.id
                        """)
                .param("minimumConfidence", minimumEvidenceConfidence)
                .param("nodeIds", nodeIds)
                .query((rs, rowNumber) -> new NodeEvidenceRow(
                        rs.getObject("node_id", UUID.class), evidence(rs)))
                .list();
        Map<UUID, Map<UUID, StoredDiagramEvidence>> grouped = new LinkedHashMap<>();
        for (NodeEvidenceRow row : rows) {
            grouped.computeIfAbsent(row.nodeId(), ignored -> new LinkedHashMap<>())
                    .putIfAbsent(row.evidence().id(), row.evidence());
        }
        Map<UUID, List<StoredDiagramEvidence>> result = new LinkedHashMap<>();
        grouped.forEach((nodeId, evidence) -> result.put(nodeId, List.copyOf(evidence.values())));
        return Map.copyOf(result);
    }

    private static StoredDiagramNode withDetails(
            StoredDiagramNode node,
            Map<UUID, Map<String, Object>> attributes,
            Map<UUID, List<StoredDiagramEvidence>> evidence) {
        return new StoredDiagramNode(
                node.id(),
                node.serviceId(),
                node.type(),
                node.label(),
                attributes.getOrDefault(node.id(), Map.of()),
                evidence.getOrDefault(node.id(), List.of()));
    }

    private Map<String, Object> attributes(String json) {
        try {
            return objectMapper.readValue(
                    json, new TypeReference<Map<String, Object>>() {});
        } catch (JacksonException exception) {
            throw new IllegalStateException("stored architecture node attributes are invalid", exception);
        }
    }

    private static StoredDiagramEvidence evidence(ResultSet rs) throws SQLException {
        return new StoredDiagramEvidence(
                rs.getObject("evidence_id", UUID.class),
                rs.getObject("repository_id", UUID.class),
                rs.getString("repository_name"),
                SourceProvider.valueOf(rs.getString("repository_provider")),
                rs.getString("repository_url"),
                rs.getString("file_path"),
                rs.getInt("start_line"),
                rs.getInt("end_line"),
                rs.getString("commit_sha"),
                rs.getString("analyzer_name"),
                rs.getDouble("confidence"));
    }

    private record Row(
            UUID relationId,
            UUID relationServiceId,
            RelationType relationType,
            StoredDiagramNode source,
            StoredDiagramNode target,
            StoredDiagramEvidence evidence) {}

    private record NodeEvidenceRow(UUID nodeId, StoredDiagramEvidence evidence) {}

    private record Material(
            UUID id,
            UUID serviceId,
            RelationType type,
            StoredDiagramNode source,
            StoredDiagramNode target,
            Map<UUID, StoredDiagramEvidence> evidence) {}
}
