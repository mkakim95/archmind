package kz.kazdream.archmind.linking.infrastructure.scheduling;

import java.util.concurrent.atomic.AtomicBoolean;
import kz.kazdream.archmind.linking.application.port.in.ProjectionStartupPort;
import org.springframework.stereotype.Component;

/**
 * Gate between the startup contract scan and indexing and reconciliation polls. A job
 * claimed before the stored resolver set version is synchronized publishes
 * against the previous contract and is reported as superseded for a reason that
 * never happened, so the poll waits for the scan instead of relying on the two
 * schedules firing in order.
 */
@Component
class ArchitectureProjectionReadiness implements ProjectionStartupPort {

    private final AtomicBoolean startupScanCompleted = new AtomicBoolean();

    /** Called once the startup scan has finished, successfully or not. */
    void markStartupScanCompleted() {
        startupScanCompleted.set(true);
    }

    @Override
    public boolean startupScanCompleted() {
        return startupScanCompleted.get();
    }
}
