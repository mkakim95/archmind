package kz.kazdream.archmind.chat.application;

import java.util.List;
import java.util.UUID;
import kz.kazdream.archmind.retrieval.domain.RetrievedRelation;

public record GroundingItem(
        String id,
        UUID serviceId,
        String serviceName,
        String type,
        double score,
        String title,
        String content,
        List<String> evidenceIds,
        List<GroundingSource> sources,
        RetrievedRelation relation,
        boolean requiresCompleteEvidence) {

    public GroundingItem {
        evidenceIds = List.copyOf(evidenceIds);
        sources = List.copyOf(sources);
    }

    public GroundingItem(
            String id,
            UUID serviceId,
            String type,
            double score,
            String title,
            String content,
            List<String> evidenceIds,
            RetrievedRelation relation) {
        this(
                id,
                serviceId,
                serviceId.toString(),
                type,
                score,
                title,
                content,
                evidenceIds,
                List.of(),
                relation, false);
    }
}
