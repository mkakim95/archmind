package kz.kazdream.archmind.servicecatalog.application.port.out;

import java.util.UUID;
import java.util.function.Supplier;
import kz.kazdream.archmind.servicecatalog.application.CatalogServiceReference;

/** Provider reads happen during preparation. Acceptance joins the caller's receipt transaction. */
public interface BranchIndexingPort {
    record InitialIndex(String sha, Supplier<UUID> accept) {}
    InitialIndex prepareInitial(CatalogServiceReference service);
    void reconcile(CatalogServiceReference service);
}
