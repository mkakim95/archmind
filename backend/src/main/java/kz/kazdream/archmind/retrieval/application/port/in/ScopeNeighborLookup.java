package kz.kazdream.archmind.retrieval.application.port.in;

import java.util.List;
import java.util.Set;
import java.util.UUID;

public interface ScopeNeighborLookup {
    List<Neighbor> find(Set<UUID> serviceIds);

    /** A single witnessed hop, retaining both interaction IDs for evidence lookup. */
    record Neighbor(UUID serviceId, UUID selectedServiceId, String resourceName,
                    UUID selectedInteractionId, UUID neighborInteractionId) {}
}
