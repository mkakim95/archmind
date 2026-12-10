package kz.kazdream.archmind.retrieval.infrastructure.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.linking.application.port.out.ProjectionReadinessQueryPort;
import kz.kazdream.archmind.linking.domain.ProjectionAvailability;
import kz.kazdream.archmind.linking.domain.ProjectionReadResult;
import kz.kazdream.archmind.retrieval.application.StructuredFactIntent;
import kz.kazdream.archmind.retrieval.application.port.out.ProjectionFactQueryPort;
import kz.kazdream.archmind.retrieval.application.port.out.RetrievalQueryPort.RetrievalCandidate;
import kz.kazdream.archmind.retrieval.domain.RetrievalEvidence;
import kz.kazdream.archmind.retrieval.domain.RetrievalResultType;
import kz.kazdream.archmind.retrieval.domain.RetrievedRelation;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@Transactional(readOnly = true)
public class JdbcProjectionFactQueryAdapter implements ProjectionFactQueryPort {

    private final JdbcClient jdbc;
    private final ProjectionReadinessQueryPort readiness;

    public JdbcProjectionFactQueryAdapter(
            JdbcClient jdbc, ProjectionReadinessQueryPort readiness) {
        this.jdbc = jdbc;
        this.readiness = readiness;
    }

    @Override
    public ProjectionReadResult<List<RetrievalCandidate>> findHttpFacts(
            StructuredFactIntent intent, Set<UUID> selectedServiceIds, int limit) {
        if (intent.kind() != StructuredFactIntent.Kind.API_CALLER
                && intent.kind() != StructuredFactIntent.Kind.API_EXPOSURE) {
            throw new IllegalArgumentException("only HTTP facts are projection-backed");
        }
        ProjectionAvailability availability = readiness.aggregate(selectedServiceIds);
        if (availability != ProjectionAvailability.READY) {
            return new ProjectionReadResult<>(availability, List.of());
        }
        String interactionType = intent.kind() == StructuredFactIntent.Kind.API_CALLER
                ? "CALLS_HTTP"
                : "EXPOSES_API";
        List<FactRow> rows = jdbc.sql("""
                        SELECT interaction.id,
                               interaction.service_id,
                               service.display_name AS service_name,
                               interaction.interaction_type,
                               interaction.confidence,
                               resource.display_name AS resource_name,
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
                        WHERE interaction.service_id IN (:serviceIds)
                          AND interaction.status = 'CONFIRMED'
                          AND interaction.interaction_type = :interactionType
                          AND (
                              lower(resource.display_name) = lower(:identifier)
                              OR lower(resource.canonical_key) = lower(:identifier)
                              OR lower(resource.canonical_key) LIKE '%' || lower(:identifier)
                              OR lower(resource.attributes::TEXT) LIKE
                                  '%' || lower(:identifier) || '%'
                          )
                        ORDER BY service.display_name, resource.display_name,
                                 interaction.id, evidence.confidence DESC, evidence.id
                        """)
                .param("serviceIds", selectedServiceIds)
                .param("interactionType", interactionType)
                .param("identifier", intent.identifier())
                .query((rs, rowNumber) -> row(rs))
                .list();
        Map<UUID, FactMaterial> grouped = new LinkedHashMap<>();
        for (FactRow row : rows) {
            FactMaterial material = grouped.computeIfAbsent(
                    row.id(), ignored -> new FactMaterial(row));
            material.evidence.putIfAbsent(row.evidence().evidenceId(), row.evidence());
        }
        List<RetrievalCandidate> result = grouped.values().stream()
                .limit(limit)
                .map(FactMaterial::candidate)
                .toList();
        return new ProjectionReadResult<>(availability, result);
    }

    private static FactRow row(ResultSet rs) throws SQLException {
        return new FactRow(
                rs.getObject("id", UUID.class),
                rs.getObject("service_id", UUID.class),
                rs.getString("service_name"),
                rs.getString("interaction_type"),
                rs.getDouble("confidence"),
                rs.getString("resource_name"),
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

    private record FactRow(
            UUID id,
            UUID serviceId,
            String serviceName,
            String interactionType,
            double confidence,
            String resourceName,
            String direction,
            RetrievalEvidence evidence) {}

    private static final class FactMaterial {
        private final FactRow row;
        private final Map<UUID, RetrievalEvidence> evidence = new LinkedHashMap<>();

        private FactMaterial(FactRow row) {
            this.row = row;
        }

        private RetrievalCandidate candidate() {
            boolean serviceToResource = "SERVICE_TO_RESOURCE".equals(row.direction());
            String source = serviceToResource ? row.serviceName() : row.resourceName();
            String target = serviceToResource ? row.resourceName() : row.serviceName();
            String verb = "CALLS_HTTP".equals(row.interactionType()) ? "calls" : "exposes";
            return new RetrievalCandidate(
                    "relation:" + row.id(),
                    row.serviceId(),
                    RetrievalResultType.STRUCTURED_FACT,
                    row.confidence(),
                    row.serviceName() + " · " + row.interactionType(),
                    row.serviceName() + " " + verb + " " + row.resourceName(),
                    List.copyOf(evidence.values()),
                    new RetrievedRelation(
                            "relation:" + row.id(), row.interactionType(), source, target));
        }
    }
}
