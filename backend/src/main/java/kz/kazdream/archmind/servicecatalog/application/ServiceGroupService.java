package kz.kazdream.archmind.servicecatalog.application;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import kz.kazdream.archmind.servicecatalog.application.port.in.ServiceGroupUseCase;
import kz.kazdream.archmind.servicecatalog.application.port.out.ServiceGroupRepository;
import kz.kazdream.archmind.servicecatalog.domain.CatalogValidationException;
import kz.kazdream.archmind.servicecatalog.domain.ServiceGroup;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class ServiceGroupService implements ServiceGroupUseCase {

    private final ServiceGroupRepository groups;
    private final Clock clock;

    @Autowired
    public ServiceGroupService(ServiceGroupRepository groups) {
        this(groups, Clock.systemUTC());
    }

    ServiceGroupService(ServiceGroupRepository groups, Clock clock) {
        this.groups = groups;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public List<ServiceGroupView> list() {
        Map<UUID, Integer> serviceCounts = groups.countServicesByGroup();
        return groups.findAll().stream()
                .map(group -> view(group, serviceCounts.getOrDefault(group.id(), 0)))
                .toList();
    }

    @Override
    public ServiceGroupView create(SaveGroupCommand command) {
        ServiceGroup parent = parent(command.parentGroupId());
        ServiceGroup group = ServiceGroup.create(command.name(), parent, clock.instant());
        rejectDuplicatePath(group, null);
        return view(groups.create(group), 0);
    }

    @Override
    public ServiceGroupView update(UUID groupId, SaveGroupCommand command) {
        ServiceGroup previous = required(groupId);
        ServiceGroup parent = parent(command.parentGroupId());
        ServiceGroup group = previous.reconfigure(command.name(), parent, clock.instant());
        rejectDeepSubtree(previous, group);
        rejectDuplicatePath(group, groupId);
        ServiceGroup saved = groups.update(previous, group);
        return view(saved, groups.countServicesByGroup().getOrDefault(saved.id(), 0));
    }

    @Override
    public void delete(UUID groupId) {
        ServiceGroup group = required(groupId);
        if (groups.hasSubgroups(group.id())) {
            throw new CatalogConflictException(
                    "GROUP_NOT_EMPTY", "Delete or move the subgroups of this group first");
        }
        if (groups.countServicesByGroup().getOrDefault(group.id(), 0) > 0) {
            throw new CatalogConflictException(
                    "GROUP_NOT_EMPTY", "Move the services out of this group before deleting it");
        }
        groups.delete(group.id());
    }

    private ServiceGroup parent(UUID parentGroupId) {
        return parentGroupId == null ? null : required(parentGroupId);
    }

    private ServiceGroup required(UUID groupId) {
        if (groupId == null) {
            throw new CatalogGroupNotFoundException(null);
        }
        return groups.findById(groupId).orElseThrow(() -> new CatalogGroupNotFoundException(groupId));
    }

    /** A move must keep the deepest subgroup inside the supported nesting depth. */
    private void rejectDeepSubtree(ServiceGroup previous, ServiceGroup group) {
        if (group.depth() <= previous.depth()) {
            return;
        }
        int height = previous.subtreeHeight(groups.deepestDescendantDepth(previous.id()));
        if (group.depth() + height >= ServiceGroup.MAX_DEPTH) {
            throw new CatalogValidationException(
                    "INVALID_GROUP_HIERARCHY",
                    "The subgroups of this group would nest deeper than "
                            + ServiceGroup.MAX_DEPTH
                            + " levels");
        }
    }

    private void rejectDuplicatePath(ServiceGroup group, UUID excludedGroupId) {
        if (groups.existsByPath(group.path(), excludedGroupId)) {
            throw new CatalogConflictException(
                    "DUPLICATE_GROUP_NAME", "A group with this name already exists next to it");
        }
    }

    private static ServiceGroupView view(ServiceGroup group, int serviceCount) {
        return new ServiceGroupView(
                group.id(),
                group.parentId(),
                group.name(),
                group.slug(),
                group.path(),
                group.depth(),
                serviceCount,
                group.createdAt(),
                group.updatedAt());
    }
}
