package kz.kazdream.archmind.retrieval.domain;

import java.util.Set;
import java.util.UUID;

public record PathRetrievalRequest(
        String query,
        String exactIdentifier,
        Set<UUID> serviceIds,
        Set<UUID> seedEvidenceIds) {

    public PathRetrievalRequest {
        if (query == null || query.isBlank() || serviceIds == null || serviceIds.isEmpty()) {
            throw new IllegalArgumentException("path retrieval request is invalid");
        }
        query = query.strip();
        exactIdentifier = exactIdentifier == null || exactIdentifier.isBlank()
                ? null
                : exactIdentifier.strip();
        serviceIds = Set.copyOf(serviceIds);
        seedEvidenceIds = seedEvidenceIds == null ? Set.of() : Set.copyOf(seedEvidenceIds);
    }

    public PathRetrievalRequest(String query, String exactIdentifier, Set<UUID> serviceIds) {
        this(query, exactIdentifier, serviceIds, Set.of());
    }
}
