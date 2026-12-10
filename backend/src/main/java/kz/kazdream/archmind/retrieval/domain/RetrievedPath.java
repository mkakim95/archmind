package kz.kazdream.archmind.retrieval.domain;

import java.util.List;

public record RetrievedPath(
        String id,
        List<ArchitecturePathStep> steps,
        double score) {

    public RetrievedPath {
        if (id == null || !id.matches("path:[0-9a-f-]{36}")
                || steps == null || steps.isEmpty() || score < 0 || score > 1) {
            throw new IllegalArgumentException("retrieved path is invalid");
        }
        steps = List.copyOf(steps);
    }
}
