package kz.kazdream.archmind.linking.infrastructure.scheduling;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import kz.kazdream.archmind.linking.LinkingProperties;
import kz.kazdream.archmind.linking.application.SingleArchitectureReconciliationWorker;
import org.junit.jupiter.api.Test;

class ScheduledArchitectureReconciliationWorkerTest {

    @Test
    void drainsAvailableJobsInOnePoll() {
        SingleArchitectureReconciliationWorker worker =
                mock(SingleArchitectureReconciliationWorker.class);
        when(worker.runOne()).thenReturn(true, true, false);

        scheduled(worker, 10, completedStartupScan()).poll();

        verify(worker, times(3)).runOne();
    }

    @Test
    void stopsDrainingAtTheConfiguredLimit() {
        SingleArchitectureReconciliationWorker worker =
                mock(SingleArchitectureReconciliationWorker.class);
        when(worker.runOne()).thenReturn(true);

        scheduled(worker, 2, completedStartupScan()).poll();

        verify(worker, times(2)).runOne();
    }

    @Test
    void claimsNothingBeforeTheStartupScanCompletes() {
        SingleArchitectureReconciliationWorker worker =
                mock(SingleArchitectureReconciliationWorker.class);

        scheduled(worker, 10, new ArchitectureProjectionReadiness()).poll();

        verifyNoInteractions(worker);
    }

    private static ArchitectureProjectionReadiness completedStartupScan() {
        ArchitectureProjectionReadiness readiness = new ArchitectureProjectionReadiness();
        readiness.markStartupScanCompleted();
        return readiness;
    }

    private static ScheduledArchitectureReconciliationWorker scheduled(
            SingleArchitectureReconciliationWorker worker,
            int maxJobsPerPoll,
            ArchitectureProjectionReadiness readiness) {
        return new ScheduledArchitectureReconciliationWorker(
                worker,
                readiness,
                new LinkingProperties(
                        Duration.ZERO,
                        Duration.ofSeconds(1),
                        Duration.ofMinutes(2),
                        Duration.ofSeconds(2),
                        Duration.ofSeconds(30),
                        5,
                        maxJobsPerPoll,
                        Duration.ZERO));
    }
}
