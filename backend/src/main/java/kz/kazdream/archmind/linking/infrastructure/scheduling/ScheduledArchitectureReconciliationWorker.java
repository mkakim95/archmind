package kz.kazdream.archmind.linking.infrastructure.scheduling;

import kz.kazdream.archmind.linking.LinkingProperties;
import kz.kazdream.archmind.linking.application.SingleArchitectureReconciliationWorker;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
final class ScheduledArchitectureReconciliationWorker {

    private final SingleArchitectureReconciliationWorker worker;
    private final ArchitectureProjectionReadiness readiness;
    private final int maxJobsPerPoll;

    ScheduledArchitectureReconciliationWorker(
            SingleArchitectureReconciliationWorker worker,
            ArchitectureProjectionReadiness readiness,
            LinkingProperties properties) {
        this.worker = worker;
        this.readiness = readiness;
        this.maxJobsPerPoll = properties.maxJobsPerPoll();
    }

    @Scheduled(
            fixedDelayString = "${archmind.linking.poll-interval:1s}",
            initialDelayString = "${archmind.linking.initial-delay:0s}",
            scheduler = LinkingSchedulingConfiguration.SCHEDULER)
    void poll() {
        if (!readiness.startupScanCompleted()) {
            return;
        }
        for (int processed = 0; processed < maxJobsPerPoll; processed++) {
            if (!worker.runOne()) {
                return;
            }
        }
    }
}
