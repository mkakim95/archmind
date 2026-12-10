package kz.kazdream.archmind.servicecatalog.application.port.out;

import java.util.UUID;

/**
 * Removes chat history that would retain references to a catalog service.
 *
 * <p>The catalog application invokes this port inside the service-removal
 * transaction before deleting the catalog aggregate.
 */
public interface ChatHistoryLifecyclePort {

    void deleteForService(UUID serviceId);
}
