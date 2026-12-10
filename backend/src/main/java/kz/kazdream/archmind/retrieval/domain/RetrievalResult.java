package kz.kazdream.archmind.retrieval.domain;

import java.util.List;
import java.util.UUID;

public record RetrievalResult(
        String key,
        UUID serviceId,
        RetrievalResultType type,
        double score,
        String title,
        String content,
        List<RetrievalEvidence> evidence,
        RetrievedRelation relation) {

    public RetrievalResult {
        evidence = List.copyOf(evidence);
    }
}
