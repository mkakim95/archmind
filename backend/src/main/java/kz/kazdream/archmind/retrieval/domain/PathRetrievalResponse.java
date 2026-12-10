package kz.kazdream.archmind.retrieval.domain;

import java.util.List;
import kz.kazdream.archmind.linking.domain.PathAvailability;
import kz.kazdream.archmind.linking.domain.ProjectionAvailability;

public record PathRetrievalResponse(
        ProjectionAvailability projectionAvailability,
        PathAvailability pathAvailability,
        List<RetrievedPath> paths) {

    public PathRetrievalResponse {
        if (projectionAvailability == null || pathAvailability == null || paths == null) {
            throw new IllegalArgumentException("path retrieval response is invalid");
        }
        paths = List.copyOf(paths);
    }
}
