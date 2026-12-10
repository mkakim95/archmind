package kz.kazdream.archmind.retrieval.domain;

import java.util.List;
import java.util.UUID;

public record ArchitecturePathStep(
        UUID interactionId,
        String id,
        GraphVertex source,
        String interaction,
        GraphVertex target,
        double confidence,
        List<RetrievalEvidence> evidence) {

    public ArchitecturePathStep {
        if (interactionId == null || id == null
                || !id.equals("relation:" + interactionId)
                || source == null || target == null
                || interaction == null || interaction.isBlank()
                || confidence < 0 || confidence > 1) {
            throw new IllegalArgumentException("architecture path step is invalid");
        }
        evidence = List.copyOf(evidence);
        if (evidence.isEmpty()) {
            throw new IllegalArgumentException("architecture path step requires evidence");
        }
    }
}
