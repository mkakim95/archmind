package kz.kazdream.archmind.retrieval.domain;

import java.util.Set;
import java.util.UUID;

public record GraphVertex(
        String id,
        Kind kind,
        UUID serviceId,
        String resourceKind,
        String label,
        Set<UUID> participatingServiceIds,
        boolean selected) {

    public GraphVertex {
        if (id == null || !id.matches("node:[0-9a-f-]{36}")
                || kind == null || label == null || label.isBlank()) {
            throw new IllegalArgumentException("graph vertex is invalid");
        }
        if (kind == Kind.SERVICE && serviceId == null) {
            throw new IllegalArgumentException("service vertex requires serviceId");
        }
        if (kind == Kind.RESOURCE && (serviceId != null || resourceKind == null || resourceKind.isBlank())) {
            throw new IllegalArgumentException("resource vertex identity is invalid");
        }
        participatingServiceIds = participatingServiceIds == null
                ? Set.of()
                : Set.copyOf(participatingServiceIds);
    }

    public enum Kind {
        SERVICE,
        RESOURCE
    }
}
