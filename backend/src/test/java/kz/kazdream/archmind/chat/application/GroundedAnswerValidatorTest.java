package kz.kazdream.archmind.chat.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import kz.kazdream.archmind.retrieval.domain.RetrievalEvidence;
import kz.kazdream.archmind.source.domain.SourceProvider;
import kz.kazdream.archmind.retrieval.domain.RetrievedRelation;
import org.junit.jupiter.api.Test;

class GroundedAnswerValidatorTest {

    private static final UUID SERVICE_ID = UUID.randomUUID();

    @Test
    void retainsOnlyCitedClaimsWhoseRelationMatchesStoredStructure() {
        RetrievalEvidence evidence = evidence();
        String evidenceId = evidence.evidenceId().toString();
        RetrievedRelation relation = new RetrievedRelation(
                "relation:" + UUID.randomUUID(),
                "CONSUMES_EVENT",
                "ResourceConsumer",
                "resource.changed");
        GroundingItem item = new GroundingItem(
                relation.id(), SERVICE_ID, "GRAPH_RELATION", 0.9, "title", "content",
                List.of(evidenceId), relation);
        GroundedClaim valid = new GroundedClaim(
                "Source consumes the event",
                List.of(evidenceId),
                new GroundedRelationClaim(
                        relation.id(), relation.type(), relation.source(), relation.target()));
        GroundedClaim unknownEvidence = new GroundedClaim(
                "Unknown citation", List.of(UUID.randomUUID().toString()), null);
        GroundedClaim uncited = new GroundedClaim("No citation", List.of(), null);
        GroundedClaim inventedRelation = new GroundedClaim(
                "Invented relation",
                List.of(evidenceId),
                new GroundedRelationClaim(
                        "relation:" + UUID.randomUUID(),
                        relation.type(), relation.source(), relation.target()));
        GroundedClaim mismatchedType = new GroundedClaim(
                "Wrong relation type",
                List.of(evidenceId),
                new GroundedRelationClaim(
                        relation.id(), "PRODUCES_EVENT", relation.source(), relation.target()));
        GroundedClaim mismatchedEndpoint = new GroundedClaim(
                "Wrong endpoint",
                List.of(evidenceId),
                new GroundedRelationClaim(
                        relation.id(), relation.type(), relation.source(), "invented.topic"));

        var result = new GroundedAnswerValidator().validate(
                new GroundedModelResponse(List.of(
                        valid,
                        unknownEvidence,
                        uncited,
                        inventedRelation,
                        mismatchedType,
                        mismatchedEndpoint)),
                List.of(item),
                Map.of(evidenceId, evidence));

        assertThat(result.claims()).containsExactly(valid);
        assertThat(result.evidence()).containsExactly(evidence);
    }

    private static RetrievalEvidence evidence() {
        return new RetrievalEvidence(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "source",
                SourceProvider.GITLAB,
                "https://gitlab.example.com/team/source.git",
                "src/ResourceConsumer.java",
                10,
                14,
                "a".repeat(40),
                "java-events",
                0.95);
    }
}
