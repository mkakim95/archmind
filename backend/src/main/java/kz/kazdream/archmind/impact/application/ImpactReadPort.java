package kz.kazdream.archmind.impact.application;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.impact.domain.ImpactGraph;

/** Reads one projection snapshot within the calling transaction. */
public interface ImpactReadPort {
    Map<UUID, String> activeServices();
    Optional<Resource> resource(UUID id, Set<UUID> scope);
    List<Resource> resolve(UUID serviceId, Collection<UUID> factIds);
    Set<UUID> unsupportedServices(Set<UUID> readyIds);
    List<ImpactGraph.Edge> edges(Set<UUID> readyIds);
    Map<UUID, Step> steps(Set<UUID> interactionIds, Set<UUID> readyIds);
    List<NameMatch> nameMatches(UUID resourceId, Set<UUID> readyIds);
    String revision(Set<UUID> scope);

    record Resource(UUID id, String kind, String namespaceKey, String displayName) {}
    record Evidence(UUID repositoryId, String repositoryName, String commitSha, String filePath,
                    Integer startLine, Integer endLine, String url) {}
    record NameMatch(UUID serviceId, String serviceName, List<Evidence> evidence) {}
    record Step(UUID interactionId, UUID serviceId, String serviceName, Resource resource,
                String interactionType, List<Evidence> evidence) {}
}
