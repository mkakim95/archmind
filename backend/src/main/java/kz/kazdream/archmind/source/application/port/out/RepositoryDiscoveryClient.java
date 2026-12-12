package kz.kazdream.archmind.source.application.port.out;

import java.util.List;
import kz.kazdream.archmind.source.domain.SourceProvider;

/** Optional, read-only inventory capability. */
public interface RepositoryDiscoveryClient {
    /** A null default branch prevents import. */
    record Entry(long projectId, String fullName, String repositoryUrl, String defaultBranch,
                 boolean archived, boolean empty, boolean fork) {}

    /** A null cursor ends the scan. Compare advertised totals across pages and against the final inventory. */
    record Page(List<Entry> items, String nextCursor, Long totalCount) {
        public Page {
            items = List.copyOf(items);
        }

        public Page(List<Entry> items, String nextCursor) {
            this(items, nextCursor, null);
        }
    }

    SourceProvider provider();

    default String normalizeNamespace(String namespace) {
        if (namespace == null || namespace.isBlank()) {
            throw new IllegalArgumentException("Namespace is required");
        }
        return namespace.strip();
    }

    Page list(String namespace, String cursor, int limit);

    default Entry refresh(Entry entry) {
        throw new SourceClientException(SourceFailureType.PROVIDER_UNAVAILABLE,
                "Repository metadata refresh is unavailable for " + provider());
    }
}
