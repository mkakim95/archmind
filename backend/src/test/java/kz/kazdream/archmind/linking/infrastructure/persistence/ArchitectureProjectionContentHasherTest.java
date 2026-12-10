package kz.kazdream.archmind.linking.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.linking.domain.CanonicalResource;
import kz.kazdream.archmind.linking.domain.InteractionStatus;
import kz.kazdream.archmind.linking.domain.InteractionSupport;
import kz.kazdream.archmind.linking.domain.ResolvedInteraction;
import kz.kazdream.archmind.linking.domain.ResourceKind;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class ArchitectureProjectionContentHasherTest {

    private static final UUID SERVICE_ID = UUID.fromString("6f56b39f-37d7-4e3a-9460-2c06a955dc53");
    private static final UUID EVIDENCE_ID = UUID.fromString("bdc00fc7-eb31-4ec2-8e92-d97167181c05");
    private static final UUID NODE_ID = UUID.fromString("767806de-148f-4e71-97f5-ddfc8c667289");

    private final ArchitectureProjectionContentHasher hasher =
            new ArchitectureProjectionContentHasher(new ObjectMapper());

    @Test
    void hashesTheMaterializedSetIndependentlyOfInputAndJsonMapOrder() {
        ResolvedInteraction first = interaction(
                "first",
                orderedMap("alpha", 1, "beta", 2),
                orderedMap("left", true, "right", false),
                new LinkedHashSet<>(List.of("CALL_SITE", "DECLARATION")),
                List.of(
                        new InteractionSupport(InteractionSupport.Kind.NODE, NODE_ID, "CALLER"),
                        new InteractionSupport(InteractionSupport.Kind.EVIDENCE, EVIDENCE_ID, "CALL_SITE"),
                        new InteractionSupport(InteractionSupport.Kind.EVIDENCE, EVIDENCE_ID, "DECLARATION"),
                        new InteractionSupport(InteractionSupport.Kind.NODE, NODE_ID, "CALLER")),
                0.9);
        ResolvedInteraction second = interaction(
                "second", Map.of("mode", "sync"), Map.of("protocol", "http"),
                Set.of("CALL_SITE"),
                List.of(new InteractionSupport(
                        InteractionSupport.Kind.EVIDENCE, EVIDENCE_ID, "CALL_SITE")),
                1.0);

        ResolvedInteraction reorderedFirst = interaction(
                "first",
                orderedMap("beta", 2, "alpha", 1),
                orderedMap("right", false, "left", true),
                new LinkedHashSet<>(List.of("DECLARATION", "CALL_SITE")),
                List.of(
                        new InteractionSupport(InteractionSupport.Kind.EVIDENCE, EVIDENCE_ID, "DECLARATION"),
                        new InteractionSupport(InteractionSupport.Kind.EVIDENCE, EVIDENCE_ID, "CALL_SITE"),
                        new InteractionSupport(InteractionSupport.Kind.NODE, NODE_ID, "CALLER")),
                0.9);
        ResolvedInteraction reorderedSecond = interaction(
                "second", Map.of("mode", "sync"), Map.of("protocol", "http"),
                Set.of("CALL_SITE"),
                List.of(new InteractionSupport(
                        InteractionSupport.Kind.EVIDENCE, EVIDENCE_ID, "CALL_SITE")),
                1.0);

        assertThat(hasher.hash(List.of(first, second)))
                .isEqualTo(hasher.hash(List.of(reorderedSecond, reorderedFirst)));
    }

    @Test
    void changesHashWhenMaterializedContentChanges() {
        ResolvedInteraction original = interaction(
                "first", Map.of(), Map.of(), Set.of("CALL_SITE"),
                List.of(new InteractionSupport(
                        InteractionSupport.Kind.EVIDENCE, EVIDENCE_ID, "CALL_SITE")),
                0.8);
        ResolvedInteraction changed = interaction(
                "first", Map.of(), Map.of(), Set.of("CALL_SITE"),
                List.of(new InteractionSupport(
                        InteractionSupport.Kind.EVIDENCE, EVIDENCE_ID, "CALL_SITE")),
                0.9);

        assertThat(hasher.hash(List.of(original))).isNotEqualTo(hasher.hash(List.of(changed)));
    }

    private static ResolvedInteraction interaction(
            String key,
            Map<String, Object> resourceAttributes,
            Map<String, Object> interactionAttributes,
            Set<String> requiredRoles,
            List<InteractionSupport> support,
            double confidence) {
        CanonicalResource resource = CanonicalResource.create(
                new ResourceKind("api-endpoint"),
                "source-service",
                key,
                "Resource " + key,
                resourceAttributes);
        return ResolvedInteraction.create(
                SERVICE_ID,
                resource,
                "CALLS_HTTP",
                InteractionStatus.CONFIRMED,
                confidence,
                key,
                "http-link-resolver",
                "1.0.0",
                requiredRoles,
                interactionAttributes,
                support);
    }

    private static Map<String, Object> orderedMap(
            String firstKey, Object firstValue, String secondKey, Object secondValue) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put(firstKey, firstValue);
        result.put(secondKey, secondValue);
        return result;
    }
}
