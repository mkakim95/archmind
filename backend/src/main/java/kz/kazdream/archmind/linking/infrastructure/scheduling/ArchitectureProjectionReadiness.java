package kz.kazdream.archmind.linking.infrastructure.scheduling;

import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.stereotype.Component;

/**
 * Gate between the startup contract scan and the reconciliation poll. A job
 * claimed before the stored resolver set version is synchronized publishes
 * against the previous contract and is reported as superseded for a reason that
 * never happened, so the poll waits for the scan instead of relying on the two
 * schedules firing in order.
 */
@Component
class ArchitectureProjectionReadiness {

    private final AtomicBoolean startupScanCompleted = new AtomicBoolean();

    /** Called once the startup scan has finished, successfully or not. */
    void markStartupScanCompleted() {
        startupScanCompleted.set(true);
    }

    boolean startupScanCompleted() {
        return startupScanCompleted.get();
    }
}
