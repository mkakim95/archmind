package kz.kazdream.archmind.servicecatalog.infrastructure.scheduling;

import kz.kazdream.archmind.servicecatalog.application.DiscoveryService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "archmind.discovery.enabled", havingValue = "true")
public class DiscoveryScheduler {
    private final DiscoveryService discovery;
    private final boolean schedulingEnabled;

    public DiscoveryScheduler(DiscoveryService discovery,
            @Value("${archmind.discovery.scheduling-enabled:false}") boolean schedulingEnabled) {
        this.discovery = discovery;
        this.schedulingEnabled = schedulingEnabled;
    }

    @Bean(defaultCandidate = false)
    ThreadPoolTaskScheduler discoveryTaskScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(3); // One each for scans, imports and reconciliation.
        scheduler.setThreadNamePrefix("archmind-discovery-");
        return scheduler;
    }

    @Scheduled(scheduler = "discoveryTaskScheduler", fixedDelayString = "${archmind.discovery.poll-delay:5s}")
    public void poll() {
        if (schedulingEnabled) discovery.scheduleDue();
        discovery.runOnePage();
    }
}
