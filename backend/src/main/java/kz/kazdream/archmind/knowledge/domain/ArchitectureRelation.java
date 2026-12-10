package kz.kazdream.archmind.knowledge.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record ArchitectureRelation(
        UUID id,
        UUID serviceId,
        UUID sourceNodeId,
        UUID targetNodeId,
        RelationType type,
        String stableKey,
        String attributesJson,
        Instant createdAt,
        Instant updatedAt) {

    public ArchitectureRelation {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(serviceId, "serviceId");
        Objects.requireNonNull(sourceNodeId, "sourceNodeId");
        Objects.requireNonNull(targetNodeId, "targetNodeId");
        Objects.requireNonNull(type, "type");
        stableKey = DomainValidation.requiredText(stableKey, "stableKey");
        attributesJson = DomainValidation.jsonObject(attributesJson, "attributesJson");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
    }
}
