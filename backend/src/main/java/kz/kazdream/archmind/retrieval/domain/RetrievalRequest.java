package kz.kazdream.archmind.retrieval.domain;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

public record RetrievalRequest(
        String query,
        Set<UUID> serviceIds,
        int limit,
        int maxContextCharacters,
        String conversationContext,
        String responseLocale) {

    public RetrievalRequest(String query, Set<UUID> serviceIds, int limit, int maxContextCharacters,
            String conversationContext) {
        this(query, serviceIds, limit, maxContextCharacters, conversationContext, "und");
    }

    public RetrievalRequest(String query, Set<UUID> serviceIds, int limit, int maxContextCharacters) {
        this(query, serviceIds, limit, maxContextCharacters, "");
    }

    public String searchQuery() {
        return conversationContext == null || conversationContext.isBlank()
                ? query : query + "\n" + conversationContext;
    }

    public RetrievalRequest {
        if (query == null || query.isBlank()) {
            throw new IllegalArgumentException("query must not be blank");
        }
        query = query.strip();
        responseLocale = responseLocale == null ? "und" : responseLocale;
        if (serviceIds == null || serviceIds.isEmpty() || serviceIds.size() > 50
                || serviceIds.stream().anyMatch(java.util.Objects::isNull)) {
            throw new IllegalArgumentException("between 1 and 50 serviceIds are required");
        }
        serviceIds = Set.copyOf(new LinkedHashSet<>(serviceIds));
        if (limit < 1 || limit > 100) {
            throw new IllegalArgumentException("limit must be between 1 and 100");
        }
        if (maxContextCharacters < 256 || maxContextCharacters > 100_000) {
            throw new IllegalArgumentException("maxContextCharacters must be between 256 and 100000");
        }
    }

    public static RetrievalRequest defaults(String query, Set<UUID> serviceIds) {
        return new RetrievalRequest(query, serviceIds, 20, 24_000);
    }
}

