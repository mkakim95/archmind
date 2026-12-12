package kz.kazdream.archmind.indexing.application;

import java.time.Clock;
import kz.kazdream.archmind.indexing.application.port.out.LegacyIndexRecoveryStore;
import kz.kazdream.archmind.indexing.infrastructure.IndexingProperties;
import kz.kazdream.archmind.servicecatalog.application.port.out.ManualFullReindexPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class LegacyIndexRecovery implements SmartInitializingSingleton {

    private static final Logger LOGGER = LoggerFactory.getLogger(LegacyIndexRecovery.class);

    private final LegacyIndexRecoveryStore store;
    private final ManualFullReindexPort reindex;
    private final IndexingProperties settings;
    private final Clock clock;

    public LegacyIndexRecovery(LegacyIndexRecoveryStore store, ManualFullReindexPort reindex,
                               IndexingProperties settings, Clock clock) {
        this.store = store;
        this.reindex = reindex;
        this.settings = settings;
        this.clock = clock;
    }

    @Override
    public void afterSingletonsInstantiated() {
        // Before the scheduler starts. Fail startup if uncertain results cannot be hidden.
        store.quarantine(clock.instant());
    }

    @Scheduled(fixedDelayString = "${archmind.indexing.retry-delay:30s}")
    public void retry() {
        var now = clock.instant();
        for (var service : store.claimDue(now, now.plus(settings.retryDelay()))) {
            try {
                // The provider lookup runs outside quarantine and the database claim transaction.
                reindex.request(service);
            } catch (RuntimeException failure) {
                LOGGER.warn("Legacy reindex deferred service={} cause={}",
                        service.serviceId(), failure.getClass().getSimpleName());
            }
        }
    }
}
