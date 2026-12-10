package kz.kazdream.archmind.indexing.domain.analysis;

import java.util.Objects;
import kz.kazdream.archmind.knowledge.domain.NodeType;

public record AnalyzedNode(
        NodeType type,
        String stableKey,
        String displayName,
        String attributesJson,
        AnalyzedEvidence evidence) {

    public AnalyzedNode {
        Objects.requireNonNull(type, "type");
        requireText(stableKey, "stableKey");
        requireText(displayName, "displayName");
        requireJsonObject(attributesJson);
        Objects.requireNonNull(evidence, "evidence");
    }

    public NodeReference reference() {
        return new NodeReference(type, stableKey);
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
    }

    private static void requireJsonObject(String value) {
        requireText(value, "attributesJson");
        String trimmed = value.trim();
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) {
            throw new IllegalArgumentException("attributesJson must be a JSON object");
        }
    }
}
