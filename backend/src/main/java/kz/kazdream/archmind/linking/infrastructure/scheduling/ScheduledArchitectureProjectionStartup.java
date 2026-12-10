package kz.kazdream.archmind.linking.infrastructure.scheduling;

import kz.kazdream.archmind.linking.infrastructure.persistence.ArchitectureProjectionStartup;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
final class ScheduledArchitectureProjectionStartup {

    private static final Logger LOGGER =
            LoggerFactory.getLogger(ScheduledArchitectureProjectionStartup.class);

    private final ArchitectureProjectionStartup startup;
    private final ArchitectureProjectionReadiness readiness;

    ScheduledArchitectureProjectionStartup(
            ArchitectureProjectionStartup startup, ArchitectureProjectionReadiness readiness) {
        this.startup = startup;
        this.readiness = readiness;
    }

    /**
     * Opens the reconciliation gate even when the scan fails, so a broken scan
     * degrades to the behavior of a worker without it instead of stalling every
     * projection silently.
     */
    @Scheduled(
            initialDelayString = "${archmind.linking.startup-scan-delay:1s}",
            scheduler = LinkingSchedulingConfiguration.SCHEDULER)
    void run() {
        try {
            startup.run();
        } catch (RuntimeException failure) {
            LOGGER.error(
                    "Architecture projection startup scan failed; reconciliation continues with the stored contract",
                    failure);
        } finally {
            readiness.markStartupScanCompleted();
        }
    }
}
