package kz.kazdream.archmind.environment.infrastructure;

import kz.kazdream.archmind.environment.application.EnvironmentRefresh;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "archmind.environment.enabled", havingValue = "true")
public record EnvironmentScheduler(EnvironmentRefresh refresh) {
    @Scheduled(fixedDelayString = "${archmind.environment.interval:30s}", initialDelayString = "10s")
    public void poll() {
        refresh.sweep();
        refresh.runOne();
    }
}
