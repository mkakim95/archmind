package kz.kazdream.archmind.diagram.domain;

import java.util.List;
import java.util.UUID;
import kz.kazdream.archmind.knowledge.domain.RelationType;

public record DiagramEdge(
        String id,
        UUID serviceId,
        String sourceNodeId,
        String targetNodeId,
        String type,
        List<UUID> evidenceIds) {

    public DiagramEdge {
        evidenceIds = List.copyOf(evidenceIds);
    }

    public DiagramEdge(
            String id,
            UUID serviceId,
            String sourceNodeId,
            String targetNodeId,
            RelationType type,
            List<UUID> evidenceIds) {
        this(id, serviceId, sourceNodeId, targetNodeId, type.name(), evidenceIds);
    }
}
