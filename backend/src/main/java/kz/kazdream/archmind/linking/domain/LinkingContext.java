package kz.kazdream.archmind.linking.domain;

import java.util.List;
import java.util.UUID;

/**
 * Stored facts of the service being reconciled, at the detail its resolvers
 * declared, together with the service catalog visible at the declared breadth.
 *
 * <p>Facts of other services are deliberately absent: they are proportional to
 * the installation rather than to this service, so a resolver asks for the peers
 * it actually referenced through {@code LinkingFactHydrator}.
 */
public record LinkingContext(
        UUID serviceId,
        UUID indexedCommitId,
        String commitSha,
        List<LinkingService> services,
        LinkingFacts facts) {

    public LinkingContext {
        services = List.copyOf(services);
        if (facts == null) {
            throw new IllegalArgumentException("linking facts must not be null");
        }
    }

    public List<LinkingNode> nodes() {
        return facts.nodes();
    }

    public List<LinkingRelation> relations() {
        return facts.relations();
    }
}
