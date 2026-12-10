package kz.kazdream.archmind.indexing.domain.analysis;

import java.util.Objects;
import java.util.UUID;
import kz.kazdream.archmind.knowledge.domain.NodeType;

public record NodeReference(UUID ownerServiceId, NodeType type, String stableKey) {

    public NodeReference(NodeType type, String stableKey) {
        this(null, type, stableKey);
    }

    public NodeReference {
        Objects.requireNonNull(type, "type");
        if (stableKey == null || stableKey.isBlank()) {
            throw new IllegalArgumentException("stableKey must not be blank");
        }
    }
}
