package kz.kazdream.archmind.retrieval.application;

import java.util.Optional;

public interface RetrievalIntentAdapter {

    Optional<RetrievalIntent> detect(String query);
}
