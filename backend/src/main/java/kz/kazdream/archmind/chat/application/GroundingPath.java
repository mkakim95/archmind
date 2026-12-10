package kz.kazdream.archmind.chat.application;

import java.util.List;

/**
 * An ordered, evidence-backed path exposed to the model. Membership is kept
 * separately from grounding items so a shared interaction has one identity.
 */
public record GroundingPath(String id, List<String> orderedStepIds) {

    public GroundingPath {
        if (id == null || !id.matches("path:[0-9a-f-]{36}")
                || orderedStepIds == null || orderedStepIds.isEmpty()) {
            throw new IllegalArgumentException("grounding path is invalid");
        }
        orderedStepIds = List.copyOf(orderedStepIds);
    }
}
