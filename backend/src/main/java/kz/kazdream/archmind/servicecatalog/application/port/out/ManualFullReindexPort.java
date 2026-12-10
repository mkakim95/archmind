package kz.kazdream.archmind.servicecatalog.application.port.out;

import java.util.UUID;
import kz.kazdream.archmind.servicecatalog.application.CatalogServiceReference;

/** Manual work is always scoped to a catalog service and a pinned branch head. */
public interface ManualFullReindexPort {

    ReindexReceipt request(CatalogServiceReference service);

    record ReindexReceipt(UUID requestId, boolean accepted) {}
}
