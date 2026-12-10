package kz.kazdream.archmind.diagram.application;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.diagram.domain.DiagramType;

public record DiagramCommand(
        String question,
        Set<UUID> serviceIds,
        DiagramType type,
        Set<String> selectedNodeIds,
        Set<String> selectedEdgeIds) {

    public DiagramCommand {
        if (question == null || question.isBlank() || question.length() > 8_000) {
            throw new DiagramRequestException(
                    "INVALID_DIAGRAM_QUESTION", "question must contain between 1 and 8000 characters");
        }
        question = question.strip();
        if (serviceIds == null || serviceIds.isEmpty() || serviceIds.size() > 50
                || serviceIds.stream().anyMatch(java.util.Objects::isNull)) {
            throw new DiagramRequestException(
                    "INVALID_SERVICE_SELECTION",
                    "between 1 and 50 selected service identifiers are required");
        }
        serviceIds = Set.copyOf(new LinkedHashSet<>(serviceIds));
        type = type == null ? DiagramType.AUTO : type;
        selectedNodeIds = immutableSelection(selectedNodeIds, "node");
        selectedEdgeIds = immutableSelection(selectedEdgeIds, "edge");
    }

    public static DiagramCommand automatic(String question, Set<UUID> serviceIds) {
        return new DiagramCommand(question, serviceIds, DiagramType.AUTO, Set.of(), Set.of());
    }

    private static Set<String> immutableSelection(Set<String> identifiers, String kind) {
        if (identifiers == null || identifiers.isEmpty()) {
            return Set.of();
        }
        if (identifiers.size() > 1_000
                || identifiers.stream().anyMatch(value -> value == null || value.isBlank())) {
            throw new DiagramRequestException(
                    "INVALID_DIAGRAM_SELECTION", "selected " + kind + " identifiers are invalid");
        }
        return Set.copyOf(new LinkedHashSet<>(identifiers));
    }
}
