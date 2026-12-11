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
        RetrievedRelation relation,
        boolean requiresCompleteEvidence) {

    public RetrievalResult(String key, UUID serviceId, RetrievalResultType type, double score, String title,
            String content, List<RetrievalEvidence> evidence, RetrievedRelation relation) {
        this(key, serviceId, type, score, title, content, evidence, relation, false);
    }

    public RetrievalResult {
        evidence = List.copyOf(evidence);
    }
}
