package kz.kazdream.archmind.knowledge.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record ArchitectureNode(
        UUID id,
        UUID serviceId,
        NodeType type,
        String stableKey,
        String displayName,
        String attributesJson,
        Instant createdAt,
        Instant updatedAt) {

    public ArchitectureNode {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(serviceId, "serviceId");
        Objects.requireNonNull(type, "type");
        stableKey = DomainValidation.requiredText(stableKey, "stableKey");
        displayName = DomainValidation.requiredText(displayName, "displayName");
        attributesJson = DomainValidation.jsonObject(attributesJson, "attributesJson");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
    }
}
