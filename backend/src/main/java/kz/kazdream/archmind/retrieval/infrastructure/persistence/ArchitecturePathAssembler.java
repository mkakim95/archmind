package kz.kazdream.archmind.retrieval.infrastructure.persistence;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import kz.kazdream.archmind.linking.domain.DeterministicUuid;
import kz.kazdream.archmind.retrieval.domain.ArchitecturePathScoring;
import kz.kazdream.archmind.retrieval.domain.ArchitecturePathStep;
import kz.kazdream.archmind.retrieval.domain.RetrievedPath;

public final class ArchitecturePathAssembler {

    List<RetrievedPath> assemble(
            List<PathCandidate> candidates,
            Map<UUID, ArchitecturePathStep> steps,
            int limit) {
        Map<String, RetrievedPath> unique = new LinkedHashMap<>();
        for (PathCandidate candidate : candidates) {
            List<ArchitecturePathStep> pathSteps = candidate.interactionIds().stream()
                    .map(steps::get)
                    .takeWhile(java.util.Objects::nonNull)
                    .toList();
            if (pathSteps.size() != candidate.interactionIds().size()) {
                continue;
            }
            String identity = candidate.interactionIds().stream()
                    .map(UUID::toString)
                    .reduce((left, right) -> left + "|" + right)
                    .orElseThrow();
            String pathId = "path:" + DeterministicUuid.v5(
                    DeterministicUuid.PATH_NAMESPACE, identity);
            double minimum = pathSteps.stream()
                    .mapToDouble(ArchitecturePathStep::confidence)
                    .min()
                    .orElse(0.0);
            double score = ArchitecturePathScoring.score(
                    minimum, pathSteps.size(), candidate.exactSeed());
            RetrievedPath path = new RetrievedPath(pathId, pathSteps, score);
            unique.merge(
                    identity,
                    path,
                    (left, right) -> left.score() >= right.score() ? left : right);
        }
        return unique.values().stream()
                .sorted(Comparator.comparingDouble(RetrievedPath::score).reversed()
                        .thenComparingInt(path -> path.steps().size())
                        .thenComparing(RetrievedPath::id))
                .limit(limit)
                .toList();
    }
}
