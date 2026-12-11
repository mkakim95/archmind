package kz.kazdream.archmind.impact.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.impact.domain.ImpactGraph.Edge;
import kz.kazdream.archmind.impact.domain.ImpactRules;
import kz.kazdream.archmind.linking.application.port.out.ProjectionReadinessQueryPort;
import kz.kazdream.archmind.linking.application.port.out.ProjectionReadinessQueryPort.ProjectionStatus;
import kz.kazdream.archmind.linking.domain.ProjectionAvailability;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class ImpactAnalysisTest {
    private final ImpactReadPort store = mock(ImpactReadPort.class);
    private final ProjectionReadinessQueryPort readiness = mock(ProjectionReadinessQueryPort.class);
    private final ImpactRules rules = mock(ImpactRules.class);
    private final ImpactAnalysis analysis = new ImpactAnalysis(store, readiness, List.of(rules));
    private final UUID resource = UUID.randomUUID();
    private final UUID first = UUID.randomUUID();
    private final UUID second = UUID.randomUUID();
    private final UUID missing = UUID.randomUUID();

    @Test
    void listsEachPageInOneRevisionAndRefusesContinuationAfterIndexChanges() {
        Set<UUID> scope = Set.of(first, second, missing);
        when(store.activeServices()).thenReturn(Map.of(first, "a", second, "b", missing, "c"));
        when(store.resource(resource, scope)).thenReturn(Optional.of(
                new ImpactReadPort.Resource(resource, "RESOURCE", "namespace", "resource")));
        var ready = new ProjectionStatus(ProjectionAvailability.READY, "rev");
        when(readiness.statuses(scope)).thenReturn(Map.of(first, ready, second, ready));
        when(store.revision(scope)).thenReturn("generation-1");
        when(rules.directInteractions()).thenReturn(Set.of("USES"));
        when(store.edges(Set.of(first, second))).thenReturn(List.of(
                new Edge(UUID.randomUUID(), first, resource, "USES"),
                new Edge(UUID.randomUUID(), second, resource, "USES")));

        var page = analysis.analyze(resource, null, 1);
        assertThat(page.coverage().ready()).isEqualTo(2);
        assertThat(page.coverage().total()).isEqualTo(3);
        assertThat(page.coverage().skipped()).extracting(ImpactAnalysis.Skipped::reason).containsExactly("NOT_BUILT");
        assertThat(page.services()).extracting(ImpactAnalysis.Row::serviceId).containsExactly(first);
        var more = analysis.analyze(resource, page.nextCursor(), 1);
        assertThat(more.services()).extracting(ImpactAnalysis.Row::serviceId).containsExactly(second);
        assertThat(more.nextCursor()).isNull();

        when(store.revision(scope)).thenReturn("generation-2");
        assertThatThrownBy(() -> analysis.analyze(resource, page.nextCursor(), 1))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(409));
        assertThatThrownBy(() -> analysis.paths(resource, first, page.revision(), null, 1))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(409));
    }
}
