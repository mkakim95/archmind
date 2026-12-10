package kz.kazdream.archmind.linking.domain;

import java.util.List;
import java.util.Map;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.UUID;

public record LinkingRelation(
        UUID id,
        UUID serviceId,
        UUID sourceNodeId,
        UUID targetNodeId,
        String type,
        Map<String, Object> attributes,
        List<LinkingEvidence> evidence) {

    public LinkingRelation {
        if (id == null || serviceId == null || sourceNodeId == null || targetNodeId == null
                || type == null || type.isBlank()) {
            throw new IllegalArgumentException("linking relation is invalid");
        }
        type = type.strip();
        attributes = attributes == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(attributes));
        evidence = List.copyOf(evidence);
    }

    public LinkingRelationIdentity identity() {
        return new LinkingRelationIdentity(
                id, serviceId, sourceNodeId, targetNodeId, type, attributes);
    }
}
