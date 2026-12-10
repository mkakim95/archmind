package kz.kazdream.archmind.linking.domain;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public record LinkingNode(
        UUID id,
        UUID serviceId,
        String type,
        String stableKey,
        String displayName,
        Map<String, Object> attributes,
        List<LinkingEvidence> evidence) {

    public LinkingNode {
        if (id == null || serviceId == null || type == null || type.isBlank()
                || stableKey == null || stableKey.isBlank()
                || displayName == null || displayName.isBlank()) {
            throw new IllegalArgumentException("linking node is invalid");
        }
        type = type.strip();
        attributes = Collections.unmodifiableMap(new LinkedHashMap<>(attributes));
        evidence = List.copyOf(evidence);
    }

    public LinkingNodeIdentity identity() {
        return new LinkingNodeIdentity(id, serviceId, type, stableKey, displayName, attributes);
    }
}
