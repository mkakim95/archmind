package kz.kazdream.archmind.servicecatalog.application.port.out;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import kz.kazdream.archmind.servicecatalog.domain.ServiceGroup;

public interface ServiceGroupRepository {

    ServiceGroup create(ServiceGroup group);

    /**
     * Persists a renamed or moved group. Implementations must rewrite the
     * materialized path and depth of every descendant in the same transaction.
     */
    ServiceGroup update(ServiceGroup previous, ServiceGroup group);

    void delete(UUID groupId);

    Optional<ServiceGroup> findById(UUID groupId);

    /** Every group ordered by materialized path, so parents precede their children. */
    List<ServiceGroup> findAll();

    boolean existsByPath(String path, UUID excludedGroupId);

    boolean hasSubgroups(UUID groupId);

    /** Number of services assigned directly to each group, keyed by group id. */
    Map<UUID, Integer> countServicesByGroup();

    /** Depth of the deepest group below {@code groupId}, or the group's own depth. */
    int deepestDescendantDepth(UUID groupId);
}
