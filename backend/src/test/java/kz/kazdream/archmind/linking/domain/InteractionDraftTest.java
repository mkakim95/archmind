package kz.kazdream.archmind.linking.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class InteractionDraftTest {

    private static final UUID SERVICE_ID = UUID.fromString("b4949388-ebf9-4d09-99ad-d655739be878");
    private static final UUID REPOSITORY_ID = UUID.fromString("265cb7b3-e452-4f18-8283-3300be239757");

    @Test
    void preservesInsertionOrderAndDeduplicatesEvidenceByRoleAndIdentity() {
        CanonicalResource resource = resource();
        InteractionDraft draft = new InteractionDraft(
                resource, "INTERACTS_WITH", "variant=primary", InteractionStatus.CONFIRMED);
        UUID nodeId = UUID.fromString("a31f525a-a41f-4e60-aa2a-58f5c51ae943");
        UUID firstEvidenceId = UUID.fromString("f4ff6988-469a-44ce-996c-9b84dd10b3e9");
        UUID secondEvidenceId = UUID.fromString("a57b1365-e0a9-4d03-9045-f1f6ff834c52");
        UUID targetEvidenceId = UUID.fromString("50c37b93-8b93-4ebc-942d-ce88b58ec172");
        LinkingEvidence first = evidence(firstEvidenceId, 0.4);
        LinkingEvidence duplicateWithHigherConfidence = evidence(firstEvidenceId, 0.9);
        LinkingEvidence second = evidence(secondEvidenceId, 0.8);
        LinkingEvidence target = evidence(targetEvidenceId, 0.85);

        draft.addSupport(InteractionSupport.Kind.NODE, nodeId, "RESOURCE");
        draft.addSupport(InteractionSupport.Kind.NODE, nodeId, "RESOURCE");
        draft.addEvidence(
                List.of(first, duplicateWithHigherConfidence, second), "ORIGIN_EVIDENCE");
        draft.addEvidence(List.of(target), "TARGET_EVIDENCE");
        Set<String> requiredRoles = Set.of("ORIGIN_EVIDENCE", "TARGET_EVIDENCE");
        double confidence = draft.confidence(requiredRoles, 0.5, 0.79);

        ResolvedInteraction interaction = draft.toResolvedInteraction(
                SERVICE_ID,
                confidence,
                "generic",
                "1.0.0",
                requiredRoles,
                Map.of("direction", "SERVICE_TO_RESOURCE"));

        assertThat(confidence).isEqualTo(0.8);
        assertThat(interaction).isEqualTo(ResolvedInteraction.create(
                SERVICE_ID,
                resource,
                "INTERACTS_WITH",
                InteractionStatus.CONFIRMED,
                0.8,
                "variant=primary",
                "generic",
                "1.0.0",
                requiredRoles,
                Map.of("direction", "SERVICE_TO_RESOURCE"),
                List.of(
                        new InteractionSupport(InteractionSupport.Kind.NODE, nodeId, "RESOURCE"),
                        new InteractionSupport(
                                InteractionSupport.Kind.EVIDENCE,
                                firstEvidenceId,
                                "ORIGIN_EVIDENCE"),
                        new InteractionSupport(
                                InteractionSupport.Kind.EVIDENCE,
                                secondEvidenceId,
                                "ORIGIN_EVIDENCE"),
                        new InteractionSupport(
                                InteractionSupport.Kind.EVIDENCE,
                                targetEvidenceId,
                                "TARGET_EVIDENCE"))));
    }

    @Test
    void scalesAndCapsConfidenceForAnUnconfirmedDraft() {
        InteractionDraft draft = new InteractionDraft(
                resource(), "INTERACTS_WITH", "", InteractionStatus.PROBABLE);
        draft.addEvidence(
                List.of(evidence(UUID.fromString("97c27443-9218-46eb-b0ac-26cbde01ba41"), 1.0)),
                "INTERACTION");

        assertThat(draft.confidence(Set.of("INTERACTION"), 0.65, 0.79)).isEqualTo(0.65);
        assertThat(draft.confidence(Set.of("INTERACTION"), 1.0, 0.79)).isEqualTo(0.79);
        assertThat(draft.confidence(Set.of("MISSING"), 0.65, 0.79)).isZero();
    }

    @Test
    void refusesToResolveARequiredRoleWithoutEvidenceSupport() {
        InteractionDraft draft = new InteractionDraft(
                resource(), "INTERACTS_WITH", "", InteractionStatus.CONFIRMED);
        draft.addEvidence(
                List.of(evidence(UUID.fromString("97c27443-9218-46eb-b0ac-26cbde01ba41"), 1.0)),
                "PRESENT");

        assertThatThrownBy(() -> draft.toResolvedInteraction(
                        SERVICE_ID,
                        1.0,
                        "generic",
                        "1.0.0",
                        Set.of("PRESENT", "MISSING"),
                        Map.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("required evidence role has no evidence support: MISSING");
    }

    private static CanonicalResource resource() {
        return CanonicalResource.create(
                new ResourceKind("GENERIC_RESOURCE"),
                "namespace",
                "resource",
                "Resource",
                Map.of());
    }

    private static LinkingEvidence evidence(UUID id, double confidence) {
        return new LinkingEvidence(
                id,
                SERVICE_ID,
                REPOSITORY_ID,
                "repository",
                "GENERIC",
                "https://source.example.test/repository.git",
                "src/resource.txt",
                1,
                2,
                "a".repeat(40),
                "generic-analyzer",
                "1.0.0",
                confidence);
    }
}
