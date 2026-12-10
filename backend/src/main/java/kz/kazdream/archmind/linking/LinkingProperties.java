package kz.kazdream.archmind.linking;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "archmind.linking")
public record LinkingProperties(
        Duration initialDelay,
        Duration pollInterval,
        Duration leaseDuration,
        Duration heartbeatInterval,
        Duration retryDelay,
        int maxAttempts,
        int maxJobsPerPoll,
        Duration startupScanDelay) {

    public LinkingProperties {
        notNegative(initialDelay, "initial-delay");
        positive(pollInterval, "poll-interval");
        positive(leaseDuration, "lease-duration");
        positive(heartbeatInterval, "heartbeat-interval");
        positive(retryDelay, "retry-delay");
        if (heartbeatInterval.compareTo(leaseDuration) >= 0) {
            throw new IllegalArgumentException(
                    "archmind.linking.heartbeat-interval must be shorter than lease-duration");
        }
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("archmind.linking.max-attempts must be positive");
        }
        if (maxJobsPerPoll < 1) {
            throw new IllegalArgumentException("archmind.linking.max-jobs-per-poll must be positive");
        }
        notNegative(startupScanDelay, "startup-scan-delay");
    }

    private static void positive(Duration value, String name) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException("archmind.linking." + name + " must be positive");
        }
    }

    private static void notNegative(Duration value, String name) {
        if (value == null || value.isNegative()) {
            throw new IllegalArgumentException(
                    "archmind.linking." + name + " must not be negative");
        }
    }
}
