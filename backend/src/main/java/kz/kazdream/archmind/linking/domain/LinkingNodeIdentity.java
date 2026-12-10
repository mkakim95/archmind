package kz.kazdream.archmind.linking.domain;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * A stored node without its evidence, used to recognize a fact before deciding
 * whether it takes part in an interaction.
 *
 * <p>It is a separate type from {@link LinkingNode} on purpose: an identity
 * carries no evidence accessor at all, so an unhydrated fact cannot be mistaken
 * for a fact that has no sources. Provenance is either present or unreachable,
 * never silently empty.
 */
public record LinkingNodeIdentity(
        UUID id,
        UUID serviceId,
        String type,
        String stableKey,
        String displayName,
        Map<String, Object> attributes) {

    public LinkingNodeIdentity {
        if (id == null || serviceId == null || type == null || type.isBlank()
                || stableKey == null || stableKey.isBlank()
                || displayName == null || displayName.isBlank()) {
            throw new IllegalArgumentException("linking node identity is invalid");
        }
        type = type.strip();
        attributes = attributes == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(attributes));
    }
}
