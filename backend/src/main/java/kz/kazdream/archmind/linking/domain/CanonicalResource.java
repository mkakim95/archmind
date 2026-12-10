package kz.kazdream.archmind.linking.domain;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

public record CanonicalResource(
        UUID id,
        ResourceKind kind,
        String namespaceKey,
        String canonicalKey,
        String displayName,
        Map<String, Object> attributes) {

    public CanonicalResource {
        if (id == null || kind == null || namespaceKey == null || namespaceKey.isBlank()
                || canonicalKey == null || canonicalKey.isBlank()
                || displayName == null || displayName.isBlank()) {
            throw new IllegalArgumentException("canonical resource identity is invalid");
        }
        namespaceKey = namespaceKey.strip();
        canonicalKey = canonicalKey.strip();
        displayName = displayName.strip();
        attributes = attributes == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(attributes));
    }

    public static CanonicalResource create(
            ResourceKind kind,
            String namespaceKey,
            String canonicalKey,
            String displayName,
            Map<String, Object> attributes) {
        UUID id = DeterministicUuid.v5(
                DeterministicUuid.RESOURCE_NAMESPACE,
                kind.value() + "|" + namespaceKey + "|" + canonicalKey);
        return new CanonicalResource(id, kind, namespaceKey, canonicalKey, displayName, attributes);
    }
}
