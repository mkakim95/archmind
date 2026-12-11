package kz.kazdream.archmind.impact.domain;

import java.util.Set;

/** Semantic direction of stored interactions, declared by their owning capability. */
public interface ImpactRules {

    record Transfer(String fromInteraction, String toInteraction) {}

    /** A probable interaction may match a known resource key within a per-service fallback namespace. */
    record NameMatchRule(String resourceKind, String interactionType, String serviceNamespacePrefix) {}

    default Set<NameMatchRule> nameMatchRules() {
        return Set.of();
    }

    Set<String> directInteractions();

    Set<Transfer> transfers();
}
