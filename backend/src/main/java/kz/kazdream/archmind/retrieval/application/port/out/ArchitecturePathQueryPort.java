package kz.kazdream.archmind.retrieval.application.port.out;

import kz.kazdream.archmind.retrieval.domain.PathRetrievalRequest;
import kz.kazdream.archmind.retrieval.domain.PathRetrievalResponse;

public interface ArchitecturePathQueryPort {

    PathRetrievalResponse findPaths(PathRetrievalRequest request);
}
