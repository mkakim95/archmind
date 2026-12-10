package kz.kazdream.archmind.linking.application.port.out;

import java.util.List;
import kz.kazdream.archmind.linking.domain.InteractionCandidate;
import kz.kazdream.archmind.linking.domain.LinkingContext;
import kz.kazdream.archmind.linking.domain.RequiredLinkingFacts;

public interface ArchitectureLinkResolver {

    String name();

    String version();

    /**
     * Generic fact types this resolver reads, with the breadth and detail each is
     * needed at. The declaration is the only thing that widens a fact query, so a
     * resolver that reads a type without declaring it will not observe it.
     */
    RequiredLinkingFacts requiredFacts();

    /**
     * Produces candidates that the reconciliation worker finalizes and validates
     * independently, so one invalid interaction does not invalidate its peers.
     *
     * <p>The context holds the reconciled service's own facts. Facts of other
     * services are reached through {@code hydrator}, which is why a resolver
     * linking across repositories must first recognize the peers it references
     * and only then ask for their facts.
     */
    List<InteractionCandidate> resolve(LinkingContext context, LinkingFactHydrator hydrator);
}
