package kz.kazdream.archmind.servicecatalog.application.port.out;

import java.time.Instant;
import java.util.UUID;

/**
 * Retires repository-scoped knowledge before its indexed files are retired.
 *
 * <p>The operation participates in the catalog application's source-change
 * transaction.
 */
public interface KnowledgeSourceLifecyclePort {

    void retireRepository(UUID serviceId, UUID repositoryId, Instant retiredAt);
}
