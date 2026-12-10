package kz.kazdream.archmind.linking.domain;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public record ResolvedInteraction(
        UUID id,
        UUID serviceId,
        CanonicalResource resource,
        String interactionType,
        InteractionStatus status,
        double confidence,
        String stableKey,
        String resolverName,
        String resolverVersion,
        Set<String> requiredEvidenceRoles,
        Map<String, Object> attributes,
        List<InteractionSupport> support) {

    public ResolvedInteraction {
        if (id == null || serviceId == null || resource == null || status == null
                || interactionType == null || interactionType.isBlank()
                || stableKey == null || stableKey.isBlank()
                || resolverName == null || resolverName.isBlank()
                || resolverVersion == null || resolverVersion.isBlank()
                || confidence < 0 || confidence > 1) {
            throw new IllegalArgumentException("resolved interaction is invalid");
        }
        requiredEvidenceRoles = requiredEvidenceRoles == null
                ? Set.of()
                : Collections.unmodifiableSet(new LinkedHashSet<>(requiredEvidenceRoles));
        if (requiredEvidenceRoles.isEmpty()
                || requiredEvidenceRoles.stream().anyMatch(value -> value == null || value.isBlank())) {
            throw new IllegalArgumentException("required evidence roles must not be empty");
        }
        attributes = attributes == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(attributes));
        support = support == null ? List.of() : List.copyOf(support);
        validateRequiredEvidenceSupport(requiredEvidenceRoles, support);
    }

    public static ResolvedInteraction create(
            UUID serviceId,
            CanonicalResource resource,
            String interactionType,
            InteractionStatus status,
            double confidence,
            String normalizedQualifierAttributes,
            String resolverName,
            String resolverVersion,
            Set<String> requiredEvidenceRoles,
            Map<String, Object> attributes,
            List<InteractionSupport> support) {
        String stableKey = interactionType + "|" + resource.id() + "|" + normalizedQualifierAttributes;
        UUID id = DeterministicUuid.v5(
                DeterministicUuid.INTERACTION_NAMESPACE, serviceId + "|" + stableKey);
        return new ResolvedInteraction(
                id, serviceId, resource, interactionType, status, confidence, stableKey,
                resolverName, resolverVersion, requiredEvidenceRoles, attributes, support);
    }

    private static void validateRequiredEvidenceSupport(
            Set<String> requiredEvidenceRoles, List<InteractionSupport> support) {
        requiredEvidenceRoles.stream()
                .filter(role -> support.stream().noneMatch(item ->
                        item.kind() == InteractionSupport.Kind.EVIDENCE
                                && role.equals(item.role())))
                .sorted()
                .findFirst()
                .ifPresent(role -> {
                    throw new IllegalArgumentException(
                            "required evidence role has no evidence support: " + role);
                });
    }
}
