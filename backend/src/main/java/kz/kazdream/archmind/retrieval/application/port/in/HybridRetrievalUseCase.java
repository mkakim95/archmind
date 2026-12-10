package kz.kazdream.archmind.retrieval.application.port.in;

import kz.kazdream.archmind.retrieval.domain.HybridRetrievalResponse;
import kz.kazdream.archmind.retrieval.domain.RetrievalRequest;

public interface HybridRetrievalUseCase {

    HybridRetrievalResponse retrieve(RetrievalRequest request);
}

