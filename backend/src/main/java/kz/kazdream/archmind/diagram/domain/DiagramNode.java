package kz.kazdream.archmind.diagram.domain;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.knowledge.domain.NodeType;

public record DiagramNode(
        String id,
        UUID serviceId,
        String type,
        String label,
        Map<String, Object> attributes,
        Set<UUID> participatingServiceIds,
        List<UUID> evidenceIds) {

    public DiagramNode {
        attributes = Collections.unmodifiableMap(new LinkedHashMap<>(attributes));
        participatingServiceIds = participatingServiceIds == null
                ? Set.of()
                : Set.copyOf(participatingServiceIds);
        evidenceIds = List.copyOf(evidenceIds);
    }

    public DiagramNode(
            String id,
            UUID serviceId,
            NodeType type,
            String label,
            Map<String, Object> attributes,
            List<UUID> evidenceIds) {
        this(
                id,
                serviceId,
                type.name(),
                label,
                attributes,
                serviceId == null ? Set.of() : Set.of(serviceId),
                evidenceIds);
    }
}
