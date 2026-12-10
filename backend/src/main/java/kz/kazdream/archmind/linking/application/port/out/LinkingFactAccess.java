package kz.kazdream.archmind.linking.application.port.out;

import kz.kazdream.archmind.linking.domain.LinkingContext;

/**
 * Facts of one reconciliation: what was loaded up front, and the handle for the
 * facts a resolver can only name once it has read them.
 */
public record LinkingFactAccess(LinkingContext context, LinkingFactHydrator hydrator) {

    public LinkingFactAccess {
        if (context == null || hydrator == null) {
            throw new IllegalArgumentException("linking fact access is invalid");
        }
    }
}
