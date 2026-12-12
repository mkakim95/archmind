package kz.kazdream.archmind.llm.application.port.out;

import java.util.UUID;

public interface EmbeddingCoverageStore {
    /** Eligible includes chunks for which no matching embedding row exists. */
    record Coverage(boolean enabled, long eligible, long ready, long pending, long failed) {}

    Coverage coverage(UUID serviceId);

    int requeueFailed(UUID serviceId);
}
