package kz.kazdream.archmind.indexing.domain.analysis;

import java.util.Objects;
import kz.kazdream.archmind.knowledge.domain.RelationType;

public record AnalyzedRelation(
        RelationType type,
        String stableKey,
        NodeReference source,
        NodeReference target,
        String attributesJson,
        AnalyzedEvidence evidence) {

    public AnalyzedRelation {
        Objects.requireNonNull(type, "type");
        if (stableKey == null || stableKey.isBlank()) {
            throw new IllegalArgumentException("stableKey must not be blank");
        }
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(target, "target");
        if (attributesJson == null || !attributesJson.trim().startsWith("{")
                || !attributesJson.trim().endsWith("}")) {
            throw new IllegalArgumentException("attributesJson must be a JSON object");
        }
        Objects.requireNonNull(evidence, "evidence");
    }
}
