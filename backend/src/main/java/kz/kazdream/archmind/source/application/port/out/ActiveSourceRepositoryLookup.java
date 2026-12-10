package kz.kazdream.archmind.source.application.port.out;

import java.util.Optional;
import java.util.UUID;
import kz.kazdream.archmind.source.domain.SourceProvider;

/**
 * Resolves the active registration a push delivery belongs to. The registry
 * that owns repositories contributes the adapter, so the source module stays
 * independent of how registrations are stored or catalogued.
 */
public interface ActiveSourceRepositoryLookup {

    /**
     * Active registration for the provider project and branch, or empty when
     * nothing indexable is registered for them.
     */
    Optional<ActiveSourceRepository> findActiveRepository(
            SourceProvider provider, long providerProjectId, String branch);

    /** Registration a push may be attributed to. */
    record ActiveSourceRepository(UUID serviceId, String repositoryUrl) {}
}
