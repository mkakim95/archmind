package kz.kazdream.archmind.linking.domain;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * A stored relation without its evidence. See {@link LinkingNodeIdentity} for
 * why identity and evidence are distinct types.
 */
public record LinkingRelationIdentity(
        UUID id,
        UUID serviceId,
        UUID sourceNodeId,
        UUID targetNodeId,
        String type,
        Map<String, Object> attributes) {

    public LinkingRelationIdentity {
        if (id == null || serviceId == null || sourceNodeId == null || targetNodeId == null
                || type == null || type.isBlank()) {
            throw new IllegalArgumentException("linking relation identity is invalid");
        }
        type = type.strip();
        attributes = attributes == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(attributes));
    }
}
