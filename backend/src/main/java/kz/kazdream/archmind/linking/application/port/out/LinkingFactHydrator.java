package kz.kazdream.archmind.linking.application.port.out;

import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.linking.domain.LinkingFacts;

/**
 * On-demand access to facts a resolver cannot know it needs until it has looked
 * at the service being reconciled.
 *
 * <p>Both operations return only types the resolver declared, so hydration
 * cannot widen a declaration. Both are batched: a resolver collects identifiers
 * across its whole pass and asks once, never per match.
 *
 * <p>Neither operation shares a read snapshot with the context it complements.
 * A fact identified during matching may be gone or unsupported by the time it is
 * hydrated, and the returned slice simply omits it. A caller that needs evidence
 * to justify an interaction must treat an absent or unsupported fact as a fact
 * it cannot confirm, rather than as a fact without sources.
 */
public interface LinkingFactHydrator {

    /**
     * Facts of the named published services, excluding the service being
     * reconciled, at the detail declared for {@code LinkingFactBand.PEERS}.
     * This bounds a cross-repository lookup by the peers a service actually
     * referenced instead of by the size of the installation.
     */
    LinkingFacts peers(Set<UUID> serviceIds);

    /**
     * The named facts with every evidence source that supports them, whichever
     * band or detail they were first observed at.
     */
    LinkingFacts hydrate(Set<UUID> nodeIds, Set<UUID> relationIds);
}
