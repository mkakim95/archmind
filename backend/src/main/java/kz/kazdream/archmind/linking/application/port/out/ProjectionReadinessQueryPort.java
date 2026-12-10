package kz.kazdream.archmind.linking.application.port.out;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.linking.domain.ProjectionAvailability;

public interface ProjectionReadinessQueryPort {

    ProjectionAvailability aggregate(Set<UUID> selectedServiceIds);

    Map<UUID, ProjectionStatus> statuses(Set<UUID> serviceIds);

    default ProjectionStatus status(UUID serviceId) {
        return statuses(Set.of(serviceId)).getOrDefault(
                serviceId, new ProjectionStatus(ProjectionAvailability.NOT_BUILT, null));
    }

    record ProjectionStatus(
            ProjectionAvailability availability,
            String indexedCommitSha) {}
}
