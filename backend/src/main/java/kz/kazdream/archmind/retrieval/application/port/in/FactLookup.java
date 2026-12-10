package kz.kazdream.archmind.retrieval.application.port.in;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** A literal lookup in published architecture facts. No model or embedding dependency. */
public interface FactLookup {
    Page search(String query, int offset);

    Optional<Fact> find(UUID id);

    record Page(List<Fact> items, boolean hasMore) {}
    record Fact(UUID id, String kind, String name, UUID serviceId, String serviceName,
                UUID repositoryId, Source source, List<Usage> usages) {}
    record Usage(String role, String symbol, Source source) {}
    record Source(String commitSha, String filePath, Integer startLine, Integer endLine, String url) {}
}
