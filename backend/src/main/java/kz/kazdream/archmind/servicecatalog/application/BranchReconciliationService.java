package kz.kazdream.archmind.servicecatalog.application;

import kz.kazdream.archmind.servicecatalog.application.port.in.CatalogLookup;
import kz.kazdream.archmind.servicecatalog.application.port.out.BranchIndexingPort;
import kz.kazdream.archmind.servicecatalog.infrastructure.persistence.JdbcImportStore;
import kz.kazdream.archmind.source.application.port.out.SourceClientException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class BranchReconciliationService {
    private static final Logger LOG = LoggerFactory.getLogger(BranchReconciliationService.class);
    private final JdbcImportStore store;
    private final CatalogLookup catalog;
    private final BranchIndexingPort indexing;

    public BranchReconciliationService(JdbcImportStore store, CatalogLookup catalog, BranchIndexingPort indexing) {
        this.store = store;
        this.catalog = catalog;
        this.indexing = indexing;
    }

    public boolean runOne(long intervalSeconds) {
        var candidate = store.nextBranch(intervalSeconds);
        if (candidate.isEmpty()) return false;
        var check = candidate.get();
        var id = check.serviceId();
        String error;
        try {
            var service = catalog.findService(id).filter(CatalogServiceReference::active);
            if (service.isEmpty()) return true;
            store.branchResult(check, indexing.reconcile(service.get()));
            return true;
        } catch (SourceClientException e) {
            error = e.failureType().name();
        } catch (RuntimeException e) {
            error = "CHECK_FAILED";
        }
        LOG.warn("Branch check failed service={} reason={}", id, error);
        store.branchFailure(check, error);
        return true;
    }
}
