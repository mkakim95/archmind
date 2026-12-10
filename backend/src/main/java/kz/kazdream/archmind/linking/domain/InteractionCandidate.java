package kz.kazdream.archmind.linking.domain;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Resolver output awaiting final domain validation by the reconciliation worker.
 *
 * <p>The candidate intentionally permits an incomplete draft so a defect in one
 * interaction can be isolated instead of failing the complete projection.
 */
public record InteractionCandidate(
        InteractionDraft draft,
        double confidence,
        Set<String> requiredEvidenceRoles,
        Map<String, Object> attributes) {

    public InteractionCandidate {
        requiredEvidenceRoles = requiredEvidenceRoles == null
                ? Set.of()
                : Collections.unmodifiableSet(new LinkedHashSet<>(requiredEvidenceRoles));
        attributes = attributes == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(attributes));
    }

    public ResolvedInteraction toResolvedInteraction(
            UUID serviceId, String resolverName, String resolverVersion) {
        if (draft == null) {
            throw new IllegalArgumentException("interaction draft must not be null");
        }
        return draft.toResolvedInteraction(
                serviceId,
                confidence,
                resolverName,
                resolverVersion,
                requiredEvidenceRoles,
                attributes);
    }

    public String stableKey() {
        return draft == null ? null : draft.stableKey();
    }
}
