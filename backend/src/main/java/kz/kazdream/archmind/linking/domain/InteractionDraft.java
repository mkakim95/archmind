package kz.kazdream.archmind.linking.domain;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class InteractionDraft {

    private final CanonicalResource resource;
    private final String interactionType;
    private final String normalizedQualifierAttributes;
    private final InteractionStatus status;
    private final Set<InteractionSupport> support = new LinkedHashSet<>();
    private final Map<String, Map<UUID, LinkingEvidence>> evidenceByRole =
            new LinkedHashMap<>();

    public InteractionDraft(
            CanonicalResource resource,
            String interactionType,
            String normalizedQualifierAttributes,
            InteractionStatus status) {
        this.resource = resource;
        this.interactionType = interactionType;
        this.normalizedQualifierAttributes = normalizedQualifierAttributes;
        this.status = status;
    }

    public CanonicalResource resource() {
        return resource;
    }

    public String interactionType() {
        return interactionType;
    }

    public InteractionStatus status() {
        return status;
    }

    public String stableKey() {
        return interactionType + "|" + resource.id() + "|" + normalizedQualifierAttributes;
    }

    public void addSupport(InteractionSupport.Kind kind, UUID id, String role) {
        support.add(new InteractionSupport(kind, id, role));
    }

    public void addEvidence(List<LinkingEvidence> evidence, String role) {
        for (LinkingEvidence item : evidence) {
            addSupport(InteractionSupport.Kind.EVIDENCE, item.id(), role);
            evidenceByRole
                    .computeIfAbsent(role, ignored -> new LinkedHashMap<>())
                    .putIfAbsent(item.id(), item);
        }
    }

    public double confidence(
            Set<String> requiredEvidenceRoles,
            double unconfirmedScale,
            double unconfirmedMaximum) {
        double minimumBestConfidence = requiredEvidenceRoles.stream()
                .mapToDouble(this::bestConfidence)
                .min()
                .orElse(0.0);
        return status == InteractionStatus.CONFIRMED
                ? minimumBestConfidence
                : Math.min(unconfirmedMaximum, minimumBestConfidence * unconfirmedScale);
    }

    public ResolvedInteraction toResolvedInteraction(
            UUID serviceId,
            double confidence,
            String resolverName,
            String resolverVersion,
            Set<String> requiredEvidenceRoles,
            Map<String, Object> attributes) {
        return ResolvedInteraction.create(
                serviceId,
                resource,
                interactionType,
                status,
                confidence,
                normalizedQualifierAttributes,
                resolverName,
                resolverVersion,
                requiredEvidenceRoles,
                attributes,
                List.copyOf(support));
    }

    private double bestConfidence(String role) {
        return evidenceByRole.getOrDefault(role, Map.of()).values().stream()
                .mapToDouble(LinkingEvidence::confidence)
                .max()
                .orElse(0.0);
    }
}
