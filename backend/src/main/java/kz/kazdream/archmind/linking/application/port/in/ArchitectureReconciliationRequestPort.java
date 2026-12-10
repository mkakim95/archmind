package kz.kazdream.archmind.linking.application.port.in;

import java.util.UUID;

public interface ArchitectureReconciliationRequestPort {

    void request(UUID serviceId, UUID indexedCommitId, String reason);

    /** Rebuilds other current projections after one service changed facts visible to resolvers. */
    default void requestAffectedBy(UUID changedServiceId, String reason) {}

    static ArchitectureReconciliationRequestPort noop() {
        return (serviceId, indexedCommitId, reason) -> {};
    }
}
