package kz.kazdream.archmind.retrieval.domain;

import java.util.List;
import kz.kazdream.archmind.linking.domain.PathAvailability;
import kz.kazdream.archmind.linking.domain.ProjectionAvailability;

public record HybridRetrievalResponse(
        String query,
        boolean directStructuredAnswer,
        int contextCharacters,
        List<RetrievalResult> results,
        List<RetrievedPath> paths,
        ProjectionAvailability projectionAvailability,
        PathAvailability pathAvailability) {

    public HybridRetrievalResponse {
        results = List.copyOf(results);
        paths = paths == null ? List.of() : List.copyOf(paths);
    }

    public HybridRetrievalResponse(
            String query,
            boolean directStructuredAnswer,
            int contextCharacters,
            List<RetrievalResult> results) {
        this(query, directStructuredAnswer, contextCharacters, results, List.of(), null, null);
    }
}
