package kz.kazdream.archmind.retrieval.infrastructure.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.retrieval.domain.ArchitecturePathStep;
import kz.kazdream.archmind.retrieval.domain.GraphVertex;
import kz.kazdream.archmind.retrieval.domain.RetrievalEvidence;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcPathStepLoader {

    private final JdbcClient jdbc;

    public JdbcPathStepLoader(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Map<UUID, ArchitecturePathStep> load(
            Set<UUID> interactionIds, Set<UUID> selectedServiceIds) {
        if (interactionIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, Set<UUID>> participants = participants(interactionIds, selectedServiceIds);
        List<StepRow> rows = jdbc.sql("""
                        SELECT interaction.id,
                               interaction.service_id,
                               service.display_name AS service_name,
                               interaction.resource_id,
                               resource.resource_kind,
                               resource.display_name AS resource_name,
                               interaction.interaction_type,
                               interaction.confidence,
                               interaction.attributes ->> 'direction' AS direction,
                               evidence.id AS evidence_id,
                               evidence.repository_id,
                               repository.display_name AS repository_name,
                               repository.provider,
                               repository.remote_uri,
                               evidence.file_path,
                               evidence.start_line,
                               evidence.end_line,
                               evidence.commit_sha,
                               evidence.analyzer_name,
                               evidence.confidence AS evidence_confidence
                        FROM active_service_resource_interaction interaction
                        JOIN registered_service service ON service.id = interaction.service_id
                        JOIN canonical_architecture_resource resource
                          ON resource.id = interaction.resource_id
                        JOIN service_resource_interaction_evidence support
                          ON support.interaction_id = interaction.id
                        JOIN active_evidence evidence ON evidence.id = support.evidence_id
                        JOIN source_repository repository ON repository.id = evidence.repository_id
                        WHERE interaction.id IN (:interactionIds)
                        ORDER BY interaction.id, evidence.confidence DESC,
                                 evidence.file_path, evidence.start_line, evidence.id
                        """)
                .param("interactionIds", interactionIds)
                .query((rs, rowNumber) -> stepRow(rs))
                .list();
        Map<UUID, MutableStep> grouped = new LinkedHashMap<>();
        for (StepRow row : rows) {
            MutableStep step = grouped.computeIfAbsent(
                    row.id(), ignored -> new MutableStep(row));
            step.evidence.putIfAbsent(row.evidence().evidenceId(), row.evidence());
        }
        Map<UUID, ArchitecturePathStep> result = new LinkedHashMap<>();
        grouped.forEach((id, mutable) -> {
            StepRow row = mutable.row;
            GraphVertex service = new GraphVertex(
                    "node:" + row.serviceId(),
                    GraphVertex.Kind.SERVICE,
                    row.serviceId(),
                    null,
                    row.serviceName(),
                    Set.of(row.serviceId()),
                    selectedServiceIds.contains(row.serviceId()));
            GraphVertex resource = new GraphVertex(
                    "node:" + row.resourceId(),
                    GraphVertex.Kind.RESOURCE,
                    null,
                    row.resourceKind(),
                    row.resourceName(),
                    participants.getOrDefault(row.resourceId(), Set.of()),
                    false);
            boolean serviceToResource = "SERVICE_TO_RESOURCE".equals(row.direction());
            ArchitecturePathStep step = new ArchitecturePathStep(
                    id,
                    "relation:" + id,
                    serviceToResource ? service : resource,
                    row.interactionType(),
                    serviceToResource ? resource : service,
                    row.confidence(),
                    List.copyOf(mutable.evidence.values()));
            result.put(id, step);
        });
        return Map.copyOf(result);
    }

    private Map<UUID, Set<UUID>> participants(
            Set<UUID> interactionIds, Set<UUID> selectedServiceIds) {
        List<ResourceParticipant> rows = jdbc.sql("""
                        SELECT DISTINCT related.resource_id, related.service_id
                        FROM active_service_resource_interaction selected
                        JOIN active_service_resource_interaction related
                          ON related.resource_id = selected.resource_id
                         AND related.status = 'CONFIRMED'
                        WHERE selected.id IN (:interactionIds)
                          AND related.service_id IN (:selectedServiceIds)
                        ORDER BY related.resource_id, related.service_id
                        """)
                .param("interactionIds", interactionIds)
                .param("selectedServiceIds", selectedServiceIds)
                .query((rs, rowNumber) -> new ResourceParticipant(
                        rs.getObject("resource_id", UUID.class),
                        rs.getObject("service_id", UUID.class)))
                .list();
        Map<UUID, Set<UUID>> result = new LinkedHashMap<>();
        rows.forEach(row -> result.computeIfAbsent(
                        row.resourceId(), ignored -> new LinkedHashSet<>())
                .add(row.serviceId()));
        return result;
    }

    private static StepRow stepRow(ResultSet rs) throws SQLException {
        return new StepRow(
                rs.getObject("id", UUID.class),
                rs.getObject("service_id", UUID.class),
                rs.getString("service_name"),
                rs.getObject("resource_id", UUID.class),
                rs.getString("resource_kind"),
                rs.getString("resource_name"),
                rs.getString("interaction_type"),
                rs.getDouble("confidence"),
                rs.getString("direction"),
                new RetrievalEvidence(
                        rs.getObject("evidence_id", UUID.class),
                        rs.getObject("repository_id", UUID.class),
                        rs.getString("repository_name"),
                        SourceProvider.valueOf(rs.getString("provider")),
                        rs.getString("remote_uri"),
                        rs.getString("file_path"),
                        rs.getInt("start_line"),
                        rs.getInt("end_line"),
                        rs.getString("commit_sha"),
                        rs.getString("analyzer_name"),
                        rs.getDouble("evidence_confidence")));
    }

    private record ResourceParticipant(UUID resourceId, UUID serviceId) {}

    private record StepRow(
            UUID id,
            UUID serviceId,
            String serviceName,
            UUID resourceId,
            String resourceKind,
            String resourceName,
            String interactionType,
            double confidence,
            String direction,
            RetrievalEvidence evidence) {}

    private static final class MutableStep {
        private final StepRow row;
        private final Map<UUID, RetrievalEvidence> evidence = new LinkedHashMap<>();

        private MutableStep(StepRow row) {
            this.row = row;
        }
    }
}
