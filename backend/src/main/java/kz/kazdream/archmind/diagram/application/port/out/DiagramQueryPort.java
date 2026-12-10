package kz.kazdream.archmind.diagram.application.port.out;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.knowledge.domain.NodeType;
import kz.kazdream.archmind.knowledge.domain.RelationType;
import kz.kazdream.archmind.source.domain.SourceProvider;

public interface DiagramQueryPort {

    List<StoredDiagramRelation> findVerifiedRelations(
            Set<UUID> serviceIds,
            Set<RelationType> relationTypes,
            double minimumEvidenceConfidence);

    record StoredDiagramNode(
            UUID id,
            UUID serviceId,
            String type,
            String label,
            Map<String, Object> attributes,
            Set<UUID> participatingServiceIds,
            List<StoredDiagramEvidence> evidence) {

        public StoredDiagramNode {
            attributes = Collections.unmodifiableMap(new LinkedHashMap<>(attributes));
            participatingServiceIds = participatingServiceIds == null
                    ? Set.of()
                    : Set.copyOf(participatingServiceIds);
            evidence = List.copyOf(evidence);
        }

        public StoredDiagramNode(
                UUID id,
                UUID serviceId,
                NodeType type,
                String label,
                Map<String, Object> attributes,
                List<StoredDiagramEvidence> evidence) {
            this(
                    id,
                    serviceId,
                    type.name(),
                    label,
                    attributes,
                    serviceId == null ? Set.of() : Set.of(serviceId),
                    evidence);
        }

        public StoredDiagramNode(
                UUID id,
                UUID serviceId,
                String type,
                String label,
                Map<String, Object> attributes,
                List<StoredDiagramEvidence> evidence) {
            this(
                    id,
                    serviceId,
                    type,
                    label,
                    attributes,
                    serviceId == null ? Set.of() : Set.of(serviceId),
                    evidence);
        }
    }

    record StoredDiagramEvidence(
            UUID id,
            UUID repositoryId,
            String repository,
            SourceProvider provider,
            String repositoryUrl,
            String filePath,
            int startLine,
            int endLine,
            String commitSha,
            String analyzer,
            double confidence) {}

    record StoredDiagramRelation(
            UUID id,
            UUID serviceId,
            String type,
            StoredDiagramNode source,
            StoredDiagramNode target,
            List<StoredDiagramEvidence> evidence) {

        public StoredDiagramRelation {
            evidence = List.copyOf(evidence);
        }

        public StoredDiagramRelation(
                UUID id,
                UUID serviceId,
                RelationType type,
                StoredDiagramNode source,
                StoredDiagramNode target,
                List<StoredDiagramEvidence> evidence) {
            this(id, serviceId, type.name(), source, target, evidence);
        }
    }
}
