package kz.kazdream.archmind.chat.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import kz.kazdream.archmind.chat.ChatProperties;
import kz.kazdream.archmind.retrieval.domain.ArchitecturePathStep;
import kz.kazdream.archmind.retrieval.domain.GraphVertex;
import kz.kazdream.archmind.retrieval.domain.RetrievalEvidence;
import kz.kazdream.archmind.retrieval.domain.RetrievalResult;
import kz.kazdream.archmind.retrieval.domain.RetrievalResultType;
import kz.kazdream.archmind.retrieval.domain.RetrievedPath;
import kz.kazdream.archmind.retrieval.domain.RetrievedRelation;
import org.springframework.stereotype.Component;

@Component
public final class GroundingContextAssembler {

    private final ChatProperties properties;

    public GroundingContextAssembler(ChatProperties properties) {
        this.properties = properties;
    }

    GroundingContext assemble(
            List<RetrievalResult> results,
            List<RetrievedPath> paths,
            Set<UUID> selectedServiceIds) {
        List<RetrievalResult> retrievedResults = groundedResults(results, selectedServiceIds);
        List<RetrievalResult> pathResults = groundedPathResults(paths, selectedServiceIds);
        List<RetrievalResult> allGrounded = mergeGrounded(pathResults, retrievedResults);
        return new GroundingContext(allGrounded, groundingPaths(paths, allGrounded));
    }

    private List<RetrievalResult> groundedResults(
            List<RetrievalResult> results,
            Set<UUID> selectedServiceIds) {
        List<RetrievalResult> grounded = new ArrayList<>();
        for (RetrievalResult result : results) {
            if (!selectedServiceIds.contains(result.serviceId())) {
                continue;
            }
            List<RetrievalEvidence> evidence = result.evidence().stream()
                    .filter(item -> item.confidence() >= properties.minimumEvidenceConfidence())
                    .toList();
            if (!evidence.isEmpty()
                    && (!result.requiresCompleteEvidence() || evidence.size() == result.evidence().size())) {
                grounded.add(new RetrievalResult(
                        result.key(), result.serviceId(), result.type(), result.score(),
                        result.title(), result.content(), evidence, result.relation(), result.requiresCompleteEvidence()));
            }
        }
        return List.copyOf(grounded);
    }

    private List<RetrievalResult> groundedPathResults(
            List<RetrievedPath> paths,
            Set<UUID> selectedServiceIds) {
        Map<String, RetrievalResult> unique = new LinkedHashMap<>();
        for (RetrievedPath path : paths) {
            for (ArchitecturePathStep step : path.steps()) {
                UUID serviceId = serviceId(step);
                if (!selectedServiceIds.contains(serviceId)) {
                    continue;
                }
                List<RetrievalEvidence> evidence = step.evidence().stream()
                        .filter(item -> item.confidence() >= properties.minimumEvidenceConfidence())
                        .toList();
                if (evidence.isEmpty()) {
                    continue;
                }
                unique.putIfAbsent(step.id(), new RetrievalResult(
                        step.id(),
                        serviceId,
                        RetrievalResultType.GRAPH_RELATION,
                        path.score(),
                        step.source().label() + " · " + step.interaction(),
                        step.source().label() + " " + step.interaction() + " " + step.target().label(),
                        evidence,
                        new RetrievedRelation(
                                step.id(),
                                step.interaction(),
                                step.source().label(),
                                step.target().label())));
            }
        }
        return List.copyOf(unique.values());
    }

    static UUID serviceId(ArchitecturePathStep step) {
        GraphVertex service = step.source().kind() == GraphVertex.Kind.SERVICE
                ? step.source()
                : step.target();
        return service.serviceId();
    }

    private static List<RetrievalResult> mergeGrounded(
            List<RetrievalResult> preferred,
            List<RetrievalResult> additional) {
        Map<String, RetrievalResult> unique = new LinkedHashMap<>();
        preferred.forEach(result -> unique.putIfAbsent(result.key(), result));
        additional.forEach(result -> unique.putIfAbsent(result.key(), result));
        return List.copyOf(unique.values());
    }

    private static List<GroundingPath> groundingPaths(
            List<RetrievedPath> retrieved,
            List<RetrievalResult> grounded) {
        Set<String> relationIds = grounded.stream()
                .map(RetrievalResult::relation)
                .filter(Objects::nonNull)
                .map(RetrievedRelation::id)
                .collect(Collectors.toSet());
        return retrieved.stream()
                .filter(path -> path.steps().stream().allMatch(step -> relationIds.contains(step.id())))
                .map(path -> new GroundingPath(
                        path.id(), path.steps().stream().map(ArchitecturePathStep::id).toList()))
                .toList();
    }

    record GroundingContext(
            List<RetrievalResult> results,
            List<GroundingPath> paths) {

        GroundingContext {
            results = List.copyOf(results);
            paths = List.copyOf(paths);
        }
    }
}
