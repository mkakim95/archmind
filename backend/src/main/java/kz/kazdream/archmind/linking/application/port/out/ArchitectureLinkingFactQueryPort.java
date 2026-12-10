package kz.kazdream.archmind.linking.application.port.out;

import java.util.UUID;
import kz.kazdream.archmind.linking.domain.RequiredLinkingFacts;

public interface ArchitectureLinkingFactQueryPort {

    /**
     * Loads the reconciled service's own facts at the declared detail, plus the
     * service catalog at the declared breadth, and returns them together with a
     * hydrator for the facts of other services. Facts outside the declaration
     * are not read, at either stage.
     */
    LinkingFactAccess open(UUID serviceId, UUID indexedCommitId, RequiredLinkingFacts required);
}
