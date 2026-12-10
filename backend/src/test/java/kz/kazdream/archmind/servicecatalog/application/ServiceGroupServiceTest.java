package kz.kazdream.archmind.servicecatalog.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import kz.kazdream.archmind.servicecatalog.application.port.out.ServiceGroupRepository;
import kz.kazdream.archmind.servicecatalog.domain.CatalogValidationException;
import kz.kazdream.archmind.servicecatalog.domain.ServiceGroup;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ServiceGroupServiceTest {

    private static final Instant NOW = Instant.parse("2026-07-22T05:00:00Z");

    private ServiceGroupRepository repository;
    private ServiceGroupService groups;

    @BeforeEach
    void setUp() {
        repository = mock(ServiceGroupRepository.class);
        groups = new ServiceGroupService(repository, Clock.fixed(NOW, ZoneOffset.UTC));
        when(repository.countServicesByGroup()).thenReturn(Map.of());
        when(repository.existsByPath(any(), any())).thenReturn(false);
        when(repository.create(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(repository.update(any(), any())).thenAnswer(invocation -> invocation.getArgument(1));
    }

    @Test
    void createsANestedGroupUnderAnExistingParent() {
        ServiceGroup platform = ServiceGroup.create("Platform", null, NOW);
        when(repository.findById(platform.id())).thenReturn(Optional.of(platform));

        ServiceGroupView created = groups.create(new SaveGroupCommand("Billing", platform.id()));

        assertThat(created.path()).isEqualTo("platform/billing");
        assertThat(created.depth()).isEqualTo(1);
        assertThat(created.parentGroupId()).isEqualTo(platform.id());
        assertThat(created.serviceCount()).isZero();
    }

    @Test
    void reportsAnUnknownParentAsAMissingGroup() {
        UUID missing = UUID.randomUUID();
        when(repository.findById(missing)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> groups.create(new SaveGroupCommand("Billing", missing)))
                .isInstanceOf(CatalogGroupNotFoundException.class);
        verify(repository, never()).create(any());
    }

    @Test
    void rejectsASecondGroupWithTheSameNameNextToIt() {
        when(repository.existsByPath("platform", null)).thenReturn(true);

        assertThatThrownBy(() -> groups.create(new SaveGroupCommand("Platform", null)))
                .isInstanceOf(CatalogConflictException.class)
                .extracting(exception -> ((CatalogConflictException) exception).code())
                .isEqualTo("DUPLICATE_GROUP_NAME");
    }

    @Test
    void listsGroupsWithTheirDirectServiceCounts() {
        ServiceGroup platform = ServiceGroup.create("Platform", null, NOW);
        ServiceGroup billing = ServiceGroup.create("Billing", platform, NOW);
        when(repository.findAll()).thenReturn(List.of(platform, billing));
        when(repository.countServicesByGroup()).thenReturn(Map.of(billing.id(), 3));

        List<ServiceGroupView> listed = groups.list();

        assertThat(listed).extracting(ServiceGroupView::path)
                .containsExactly("platform", "platform/billing");
        assertThat(listed).extracting(ServiceGroupView::serviceCount).containsExactly(0, 3);
    }

    @Test
    void refusesToMoveAGroupWhenItsSubtreeWouldNestTooDeep() {
        ServiceGroup root = ServiceGroup.create("Root", null, NOW);
        ServiceGroup moved = ServiceGroup.create("Moved", null, NOW);
        ServiceGroup deepParent = deepGroup(ServiceGroup.MAX_DEPTH - 2);
        when(repository.findById(moved.id())).thenReturn(Optional.of(moved));
        when(repository.findById(deepParent.id())).thenReturn(Optional.of(deepParent));
        when(repository.findById(root.id())).thenReturn(Optional.of(root));
        when(repository.deepestDescendantDepth(moved.id())).thenReturn(2);

        assertThatThrownBy(() -> groups.update(moved.id(), new SaveGroupCommand("Moved", deepParent.id())))
                .isInstanceOf(CatalogValidationException.class)
                .hasMessageContaining("nest deeper");
        verify(repository, never()).update(any(), any());
    }

    @Test
    void movesAGroupWhenItsSubtreeStillFits() {
        ServiceGroup platform = ServiceGroup.create("Platform", null, NOW);
        ServiceGroup billing = ServiceGroup.create("Billing", null, NOW);
        when(repository.findById(platform.id())).thenReturn(Optional.of(platform));
        when(repository.findById(billing.id())).thenReturn(Optional.of(billing));
        when(repository.deepestDescendantDepth(billing.id())).thenReturn(1);

        ServiceGroupView moved = groups.update(billing.id(), new SaveGroupCommand("Billing", platform.id()));

        assertThat(moved.path()).isEqualTo("platform/billing");
        verify(repository).update(any(), any());
    }

    @Test
    void keepsGroupsThatStillHoldSubgroupsOrServices() {
        ServiceGroup platform = ServiceGroup.create("Platform", null, NOW);
        when(repository.findById(platform.id())).thenReturn(Optional.of(platform));
        when(repository.hasSubgroups(platform.id())).thenReturn(true);

        assertThatThrownBy(() -> groups.delete(platform.id()))
                .isInstanceOf(CatalogConflictException.class)
                .extracting(exception -> ((CatalogConflictException) exception).code())
                .isEqualTo("GROUP_NOT_EMPTY");

        when(repository.hasSubgroups(platform.id())).thenReturn(false);
        when(repository.countServicesByGroup()).thenReturn(Map.of(platform.id(), 1));

        assertThatThrownBy(() -> groups.delete(platform.id()))
                .isInstanceOf(CatalogConflictException.class);
        verify(repository, never()).delete(any());
    }

    @Test
    void deletesAnEmptyGroup() {
        ServiceGroup platform = ServiceGroup.create("Platform", null, NOW);
        when(repository.findById(platform.id())).thenReturn(Optional.of(platform));

        groups.delete(platform.id());

        verify(repository).delete(platform.id());
    }

    private static ServiceGroup deepGroup(int depth) {
        ServiceGroup group = ServiceGroup.create("Level 0", null, NOW);
        for (int level = 1; level <= depth; level++) {
            group = ServiceGroup.create("Level " + level, group, NOW);
        }
        return group;
    }
}
