package kz.kazdream.archmind.indexing.infrastructure;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "archmind.indexing")
public record IndexWorkerProperties(int workers, Duration shutdownGrace) {
    public IndexWorkerProperties {
        if (workers < 1 || workers > 4) {
            throw new IllegalArgumentException("archmind.indexing.workers must be between 1 and 4");
        }
        if (shutdownGrace == null || shutdownGrace.isNegative()) {
            throw new IllegalArgumentException("archmind.indexing.shutdown-grace must be non-negative");
        }
    }
}
