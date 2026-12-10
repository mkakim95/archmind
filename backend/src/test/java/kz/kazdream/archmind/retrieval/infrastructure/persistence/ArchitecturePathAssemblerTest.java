package kz.kazdream.archmind.retrieval.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.retrieval.domain.ArchitecturePathStep;
import kz.kazdream.archmind.retrieval.domain.GraphVertex;
import kz.kazdream.archmind.retrieval.domain.RetrievalEvidence;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.junit.jupiter.api.Test;

class ArchitecturePathAssemblerTest {

    private static final UUID SOURCE_SERVICE = id("00000000-0000-0000-0000-000000000001");
    private static final UUID TARGET_SERVICE = id("00000000-0000-0000-0000-000000000002");
    private static final UUID RESOURCE = id("00000000-0000-0000-0000-000000000003");
    private static final UUID OUTGOING = id("00000000-0000-0000-0000-000000000004");
    private static final UUID INCOMING = id("00000000-0000-0000-0000-000000000005");
    private static final UUID MISSING = id("00000000-0000-0000-0000-000000000006");

    private final ArchitecturePathAssembler assembler = new ArchitecturePathAssembler();

    @Test
    void discardsCandidateWhenAnyLoadedStepIsMissing() {
        List<PathCandidate> candidates = List.of(
                new PathCandidate(List.of(OUTGOING, MISSING), false),
                new PathCandidate(List.of(OUTGOING, INCOMING), false));

        var paths = assembler.assemble(candidates, completeSteps(), 10);

        assertThat(paths).singleElement().satisfies(path ->
                assertThat(path.steps())
                        .extracting(ArchitecturePathStep::interactionId)
                        .containsExactly(OUTGOING, INCOMING));
    }

    @Test
    void deduplicatesInteractionSequenceAndKeepsTheHigherExactSeedScore() {
        List<PathCandidate> candidates = List.of(
                new PathCandidate(List.of(OUTGOING, INCOMING), false),
                new PathCandidate(List.of(OUTGOING, INCOMING), true));

        var paths = assembler.assemble(candidates, completeSteps(), 10);

        assertThat(paths).singleElement().satisfies(path ->
                assertThat(path.score()).isCloseTo(0.86, within(1.0e-12)));
    }

    private static Map<UUID, ArchitecturePathStep> completeSteps() {
        GraphVertex source = service(SOURCE_SERVICE, "source-service");
        GraphVertex target = service(TARGET_SERVICE, "target-service");
        GraphVertex resource = new GraphVertex(
                "node:" + RESOURCE,
                GraphVertex.Kind.RESOURCE,
                null,
                "GENERIC_RESOURCE",
                "shared-resource",
                Set.of(SOURCE_SERVICE, TARGET_SERVICE),
                false);
        return Map.of(
                OUTGOING,
                step(OUTGOING, source, resource),
                INCOMING,
                step(INCOMING, resource, target));
    }

    private static ArchitecturePathStep step(
            UUID interactionId, GraphVertex source, GraphVertex target) {
        return new ArchitecturePathStep(
                interactionId,
                "relation:" + interactionId,
                source,
                "USES_RESOURCE",
                target,
                0.9,
                List.of(evidence(interactionId)));
    }

    private static GraphVertex service(UUID serviceId, String label) {
        return new GraphVertex(
                "node:" + serviceId,
                GraphVertex.Kind.SERVICE,
                serviceId,
                null,
                label,
                Set.of(serviceId),
                true);
    }

    private static RetrievalEvidence evidence(UUID interactionId) {
        return new RetrievalEvidence(
                interactionId,
                id("00000000-0000-0000-0000-000000000007"),
                "source-repository",
                SourceProvider.GITLAB,
                "https://git.example.test/neutral/source-repository.git",
                "src/arbitrary/ArchitectureFacts.txt",
                1,
                1,
                "a".repeat(40),
                "test-path-analyzer",
                1.0);
    }

    private static UUID id(String value) {
        return UUID.fromString(value);
    }
}
