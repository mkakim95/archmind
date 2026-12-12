package kz.kazdream.archmind.operations.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import kz.kazdream.archmind.linking.domain.ProjectionAvailability;
import kz.kazdream.archmind.llm.application.port.out.EmbeddingCoverageStore.Coverage;

public interface OperationsQuery {
    Page read(int offset, int limit, Instant now);

    record Page(List<Item> items, boolean hasMore, Instant asOf) {}

    enum HeadStatus { UNKNOWN, CURRENT, CATCHING_UP, DRIFTED }

    record Item(
            UUID serviceId,
            String serviceName,
            String publishedSha,
            Long publicationGeneration,
            String latestAttemptStatus,
            String latestAttemptCommit,
            Instant oldestWaitingAt,
            Instant nextRetryAt,
            Instant lastHeartbeatAt,
            ProjectionAvailability projectionStatus,
            Coverage embeddingCoverage,
            HeadStatus headStatus,
            List<String> reasons) {}
}
