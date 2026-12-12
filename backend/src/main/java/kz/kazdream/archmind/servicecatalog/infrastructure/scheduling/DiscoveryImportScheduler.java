package kz.kazdream.archmind.servicecatalog.infrastructure.scheduling;

import java.time.Duration;
import kz.kazdream.archmind.servicecatalog.application.BranchReconciliationService;
import kz.kazdream.archmind.servicecatalog.application.DiscoveryImportService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "archmind.discovery.enabled", havingValue = "true")
public class DiscoveryImportScheduler {
    private final DiscoveryImportService imports;
    private final BranchReconciliationService branches;
    private final boolean reconcile;
    private final long intervalSeconds;

    public DiscoveryImportScheduler(DiscoveryImportService imports, BranchReconciliationService branches,
            @Value("${archmind.discovery.reconciliation-enabled:false}") boolean reconcile,
            @Value("${archmind.discovery.reconciliation-interval:15m}") Duration interval) {
        this.imports = imports;
        this.branches = branches;
        this.reconcile = reconcile;
        this.intervalSeconds = interval.toSeconds();
        if (intervalSeconds < 1) throw new IllegalArgumentException("Branch check interval must be positive");
    }

    @Scheduled(fixedDelay = 1000, scheduler = "discoveryTaskScheduler")
    public void importNext() {
        imports.runOneItem();
    }

    @Scheduled(fixedDelay = 1000, scheduler = "discoveryTaskScheduler")
    public void checkBranch() {
        if (reconcile) branches.runOne(intervalSeconds);
    }
}
