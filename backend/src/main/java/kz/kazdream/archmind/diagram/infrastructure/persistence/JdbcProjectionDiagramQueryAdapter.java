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
import kz.kazdream.archmind.diagram.application.port.out.DiagramQueryPort.StoredDiagramEvidence;
import kz.kazdream.archmind.diagram.application.port.out.DiagramQueryPort.StoredDiagramNode;
import kz.kazdream.archmind.diagram.application.port.out.DiagramQueryPort.StoredDiagramRelation;
import kz.kazdream.archmind.diagram.application.port.out.ProjectionDiagramQueryPort;
import kz.kazdream.archmind.linking.application.port.out.ProjectionReadinessQueryPort;
import kz.kazdream.archmind.linking.domain.ProjectionAvailability;
import kz.kazdream.archmind.linking.domain.ProjectionReadResult;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

@Repository
@Transactional(readOnly = true)
public class JdbcProjectionDiagramQueryAdapter implements ProjectionDiagramQueryPort {

    private final JdbcClient jdbc;
    private final ObjectMapper objectMapper;
    private final ProjectionReadinessQueryPort readiness;

    public JdbcProjectionDiagramQueryAdapter(
            JdbcClient jdbc,
            ObjectMapper objectMapper,
            ProjectionReadinessQueryPort readiness) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.readiness = readiness;
    }

    @Override
    public ProjectionReadResult<List<StoredDiagramRelation>> findVerifiedInteractions(
            Set<UUID> selectedServiceIds,
            Set<String> interactionTypes,
            double minimumEvidenceConfidence) {
        ProjectionAvailability availability = readiness.aggregate(selectedServiceIds);
        if (availability != ProjectionAvailability.READY) {
            return new ProjectionReadResult<>(availability, List.of());
        }
        boolean allTypes = interactionTypes == null || interactionTypes.isEmpty();
        List<String> boundedTypes = allTypes ? List.of("__ALL__") : List.copyOf(interactionTypes);
        List<Row> rows = jdbc.sql("""
                        SELECT interaction.id AS interaction_id,
                               interaction.service_id,
                               service.display_name AS service_name,
                               interaction.interaction_type,
                               interaction.attributes::TEXT AS interaction_attributes,
                               resource.id AS resource_id,
                               resource.resource_kind,
                               resource.display_name AS resource_name,
                               resource.attributes::TEXT AS resource_attributes,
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
                        FROM active_service_resource_interaction interaction
                        JOIN registered_service service ON service.id = interaction.service_id
                        JOIN canonical_architecture_resource resource
                          ON resource.id = interaction.resource_id
                        JOIN service_resource_interaction_evidence support
                          ON support.interaction_id = interaction.id
                        JOIN active_evidence evidence
                          ON evidence.id = support.evidence_id
                         AND evidence.confidence >= :minimumConfidence
                        JOIN source_repository repository
                          ON repository.id = evidence.repository_id
                        WHERE interaction.service_id IN (:serviceIds)
                          AND interaction.status = 'CONFIRMED'
                          AND (:allTypes OR interaction.interaction_type IN (:interactionTypes))
                        ORDER BY interaction.interaction_type,
                                 interaction.resource_id,
                                 interaction.service_id,
                                 interaction.id,
                                 evidence.confidence DESC,
                                 evidence.file_path,
                                 evidence.start_line,
                                 evidence.id
                        """)
                .param("minimumConfidence", minimumEvidenceConfidence)
                .param("serviceIds", selectedServiceIds)
                .param("allTypes", allTypes)
                .param("interactionTypes", boundedTypes)
                .query((rs, rowNumber) -> row(rs))
                .list();

        Map<UUID, Set<UUID>> participants = new LinkedHashMap<>();
        Map<UUID, Material> interactions = new LinkedHashMap<>();
        for (Row row : rows) {
            participants.computeIfAbsent(row.resourceId(), ignored -> new LinkedHashSet<>())
                    .add(row.serviceId());
            Material material = interactions.computeIfAbsent(row.interactionId(), ignored ->
                    new Material(row, new LinkedHashMap<>()));
            material.evidence().putIfAbsent(row.evidence().id(), row.evidence());
        }

        List<StoredDiagramRelation> result = new ArrayList<>();
        for (Material material : interactions.values()) {
            Row row = material.row();
            String direction = text(attributes(row.interactionAttributes()), "direction");
            if (!"SERVICE_TO_RESOURCE".equals(direction)
                    && !"RESOURCE_TO_SERVICE".equals(direction)) {
                continue;
            }
            List<StoredDiagramEvidence> evidence = List.copyOf(material.evidence().values());
            StoredDiagramNode service = new StoredDiagramNode(
                    row.serviceId(),
                    row.serviceId(),
                    "SERVICE",
                    row.serviceName(),
                    Map.of(),
                    Set.of(row.serviceId()),
                    evidence);
            StoredDiagramNode resource = new StoredDiagramNode(
                    row.resourceId(),
                    null,
                    row.resourceKind(),
                    row.resourceName(),
                    attributes(row.resourceAttributes()),
                    participants.getOrDefault(row.resourceId(), Set.of()),
                    evidence);
            boolean serviceToResource = "SERVICE_TO_RESOURCE".equals(direction);
            result.add(new StoredDiagramRelation(
                    row.interactionId(),
                    row.serviceId(),
                    row.interactionType(),
                    serviceToResource ? service : resource,
                    serviceToResource ? resource : service,
                    evidence));
        }
        return new ProjectionReadResult<>(availability, List.copyOf(result));
    }

    private Row row(ResultSet rs) throws SQLException {
        return new Row(
                rs.getObject("interaction_id", UUID.class),
                rs.getObject("service_id", UUID.class),
                rs.getString("service_name"),
                rs.getString("interaction_type"),
                rs.getString("interaction_attributes"),
                rs.getObject("resource_id", UUID.class),
                rs.getString("resource_kind"),
                rs.getString("resource_name"),
                rs.getString("resource_attributes"),
                new StoredDiagramEvidence(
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
                        rs.getDouble("confidence")));
    }

    private Map<String, Object> attributes(String json) {
        try {
            return objectMapper.readValue(
                    json, new TypeReference<Map<String, Object>>() {});
        } catch (JacksonException exception) {
            throw new IllegalStateException("stored projection attributes are invalid", exception);
        }
    }

    private static String text(Map<String, Object> attributes, String key) {
        Object value = attributes.get(key);
        return value == null || value.toString().isBlank() ? null : value.toString();
    }

    private record Row(
            UUID interactionId,
            UUID serviceId,
            String serviceName,
            String interactionType,
            String interactionAttributes,
            UUID resourceId,
            String resourceKind,
            String resourceName,
            String resourceAttributes,
            StoredDiagramEvidence evidence) {}

    private record Material(Row row, Map<UUID, StoredDiagramEvidence> evidence) {}
}
