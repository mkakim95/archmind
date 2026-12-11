package kz.kazdream.archmind.impact.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.capability.database.DatabaseArchitectureLinkResolver;
import kz.kazdream.archmind.capability.http.HttpArchitectureLinkResolver;
import kz.kazdream.archmind.capability.kafka.KafkaArchitectureLinkResolver;
import kz.kazdream.archmind.impact.domain.ImpactGraph.Edge;
import kz.kazdream.archmind.impact.domain.ImpactGraph.Path;
import kz.kazdream.archmind.impact.domain.ImpactGraph.PathPage;
import kz.kazdream.archmind.impact.domain.ImpactGraph.Service;
import org.junit.jupiter.api.Test;

class ImpactGraphTest {
    private final List<Edge> edges = new ArrayList<>();
    private final List<ImpactRules> rules = List.of(new HttpArchitectureLinkResolver(),
            new KafkaArchitectureLinkResolver(), new DatabaseArchitectureLinkResolver());

    @Test
    void directRolesComeFromCapabilitiesAndPreserveDistinctEvidence() {
        edge(1, 10, "CALLS_HTTP");
        edge(2, 10, "EXPOSES_API");
        edge(3, 11, "PRODUCES_EVENT");
        edge(4, 11, "CONSUMES_EVENT");
        Edge read = edge(5, 12, "READS_TABLE");
        Edge write = edge(5, 12, "WRITES_TABLE");
        edge(6, 12, "UNSUPPORTED");
        ImpactGraph graph = graph();

        assertThat(graph.summary(id(10)).services()).containsExactly(new Service(id(1), List.of("CALLS_HTTP"), true, true));
        assertThat(graph.summary(id(11)).services()).containsExactly(new Service(id(4), List.of("CONSUMES_EVENT"), true, true));
        assertThat(graph.summary(id(12)).services()).containsExactly(
                new Service(id(5), List.of("READS_TABLE", "WRITES_TABLE"), true, true));
        assertThat(graph.paths(id(12), id(5), null, 2).paths()).containsExactly(
                new Path(List.of(read), List.of()), new Path(List.of(write), List.of()));
    }

    @Test
    void carriesGapsAcrossTypedTransfersAndKeepsConfirmedAndCandidatePaths() {
        Edge rootA = edge(1, 10, "CONSUMES_EVENT");
        Edge call = edge(1, 11, "CALLS_HTTP");
        Edge expose = edge(2, 11, "EXPOSES_API");
        Edge write = edge(2, 12, "WRITES_TABLE");
        Edge read = edge(3, 12, "READS_TABLE");
        Edge rootC = edge(3, 10, "CONSUMES_EVENT");
        edge(4, 11, "CALLS_HTTP"); // Another caller alone is not downstream of this HTTP call.
        edge(5, 12, "WRITES_TABLE");
        Edge api = edge(3, 13, "EXPOSES_API");
        Edge external = edge(6, 13, "CALLS_HTTP");
        ImpactGraph graph = graph();

        assertThat(graph.summary(id(10)).services()).containsExactly(
                new Service(id(1), List.of("CONSUMES_EVENT"), true, true),
                new Service(id(2), List.of("EXPOSES_API"), false, false),
                new Service(id(3), List.of("CONSUMES_EVENT"), true, true),
                new Service(id(6), List.of("CALLS_HTTP"), false, false));
        Path proven = new Path(List.of(rootC), List.of());
        Path candidate = new Path(List.of(rootA, call, expose, write, read), List.of(1, 3));
        assertThat(allPaths(graph, 10, 3)).containsExactly(proven, candidate);
        assertThat(allPaths(graph, 10, 6)).containsExactlyInAnyOrder(
                new Path(List.of(rootC, api, external), List.of(1)),
                new Path(List.of(rootA, call, expose, write, read, api, external), List.of(1, 3, 5)));
    }

    @Test
    void aWriteToTheSelectedTableAndACandidateReadOfAnotherTableRemainDistinct() {
        Edge directWrite = edge(1, 10, "WRITES_TABLE");
        Edge directRead = edge(2, 10, "READS_TABLE");
        Edge writesElsewhere = edge(2, 11, "WRITES_TABLE");
        Edge readsElsewhere = edge(1, 11, "READS_TABLE");
        ImpactGraph graph = graph();

        assertThat(graph.summary(id(10)).services()).containsExactly(
                new Service(id(1), List.of("WRITES_TABLE"), true, true),
                new Service(id(2), List.of("READS_TABLE"), true, true));
        assertThat(allPaths(graph, 10, 1)).containsExactlyInAnyOrder(
                new Path(List.of(directWrite), List.of()),
                new Path(List.of(directRead, writesElsewhere, readsElsewhere), List.of(1)));
    }

    @Test
    void honorsIndependentAdapterSemanticsWithoutDepthOrFanoutCutoffs() {
        ImpactRules custom = new ImpactRules() {
            public Set<String> directInteractions() { return Set.of("RECEIVES"); }
            public Set<Transfer> transfers() { return Set.of(new Transfer("SENDS", "RECEIVES")); }
        };
        for (int s = 1; s <= 30; s++) {
            edge(s, 100, "RECEIVES");
        }
        for (int s = 30; s < 100; s++) {
            edge(s, 100 + s, "SENDS");
            edge(s + 1, 100 + s, "RECEIVES");
        }
        edge(100, 999, "SENDS");
        edge(30, 999, "RECEIVES");

        ImpactGraph graph = new ImpactGraph(edges, List.of(custom));
        assertThat(graph.summary(id(100)).services()).hasSize(100).filteredOn(Service::direct).hasSize(30);
        assertThat(allPaths(graph, 100, 100)).singleElement().satisfies(path -> {
            assertThat(path.edges()).hasSize(141);
            assertThat(path.gapBefore()).hasSize(70);
        });
        assertThat(allPaths(graph, 100, 30)).hasSize(1);
    }

    @Test
    void aLoopAtAProviderDoesNotCreateAPathToASiblingCaller() {
        edge(1, 100, "CONSUMES_EVENT");
        edge(1, 101, "CALLS_HTTP");
        edge(2, 101, "EXPOSES_API");
        edge(3, 101, "CALLS_HTTP");
        edge(2, 102, "PRODUCES_EVENT");
        edge(4, 102, "CONSUMES_EVENT");
        edge(4, 103, "PRODUCES_EVENT");
        edge(2, 103, "CONSUMES_EVENT");

        assertThat(graph().summary(id(100)).services()).extracting(Service::serviceId)
                .containsExactly(id(1), id(2), id(4));
        assertThat(allPaths(graph(), 100, 3)).isEmpty();
    }

    @Test
    void reachabilityDoesNotEnumerateTheExponentiallyManyPathsInADiamondChain() {
        edge(1, 1000, "CONSUMES_EVENT");
        for (int layer = 0; layer < 40; layer++) {
            int source = 1 + layer * 3;
            int resource = 2000 + layer * 3;
            edge(source, resource, "PRODUCES_EVENT");
            edge(source + 1, resource, "CONSUMES_EVENT");
            edge(source + 2, resource, "CONSUMES_EVENT");
            edge(source + 1, resource + 1, "PRODUCES_EVENT");
            edge(source + 2, resource + 2, "PRODUCES_EVENT");
            edge(source + 3, resource + 1, "CONSUMES_EVENT");
            edge(source + 3, resource + 2, "CONSUMES_EVENT");
        }

        Edge separateConsumer = edge(999, 1000, "CONSUMES_EVENT");
        PathPage single = graph().paths(id(1000), id(999), null, 1, 2);
        assertThat(single.paths()).containsExactly(new Path(List.of(separateConsumer), List.of()));
        assertThat(single.nextCursor()).isNull();
        assertThat(single.incomplete()).isFalse();

        var summary = graph().summary(id(1000));
        assertThat(summary.complete()).isTrue();
        assertThat(summary.services()).hasSize(122);
        PathPage page = graph().paths(id(1000), id(121), null, 2);
        assertThat(page.paths()).hasSize(2).doesNotHaveDuplicates();
        assertThat(page.nextCursor()).isNotBlank();
        assertThat(page.incomplete()).isFalse();
    }

    @Test
    void deterministicPaginationResumesAfterAWorkLimitEvenBeforeTheFirstResult() {
        for (int s = 1; s <= 50; s++) {
            edge(s, 100, "CONSUMES_EVENT");
            edge(s, 100 + s, "PRODUCES_EVENT");
            edge(99, 100 + s, "CONSUMES_EVENT");
        }
        List<Path> expected = allPaths(graph(), 100, 99);
        Collections.reverse(edges);
        ImpactGraph graph = graph();
        Set<String> cursors = new HashSet<>();
        List<Path> paged = new ArrayList<>();
        String cursor = null;
        do {
            PathPage page = graph.paths(id(100), id(99), cursor, 3, 2);
            if (cursor == null) {
                assertThat(page.paths()).isEmpty();
                assertThat(page.incomplete()).isTrue();
            }
            paged.addAll(page.paths());
            cursor = page.nextCursor();
            assertThat(cursors.add(cursor)).isTrue();
        } while (cursor != null);

        assertThat(paged).hasSize(50).containsExactlyElementsOf(expected);
        assertThatThrownBy(() -> graph.paths(id(100), id(99), "AAAA", 1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void interruptedSummaryRetainsAllDirectConsumersAndOnlyWitnessedRoles() {
        for (int service = 1; service <= 50; service++) {
            edge(service, 1000, "CONSUMES_EVENT");
            edge(service, 2000 + service, "PRODUCES_EVENT");
            edge(service + 50, 2000 + service, "CONSUMES_EVENT");
        }

        var partial = graph().summary(id(1000), 3);
        assertThat(partial.complete()).isFalse();
        assertThat(partial.services()).filteredOn(Service::direct).hasSize(50);
        assertThat(partial.services()).allSatisfy(row -> assertThat(row.roles()).containsExactly("CONSUMES_EVENT"));

        var full = graph().summary(id(1000));
        assertThat(full.complete()).isTrue();
        assertThat(full.services()).hasSize(100);
    }

    @Test
    void aSimpleAlternativeThroughAnotherServiceCanReachTheOtherHttpClient() {
        edge(1, 100, "CONSUMES_EVENT");
        edge(1, 101, "CALLS_HTTP");
        edge(2, 101, "EXPOSES_API");
        edge(3, 101, "CALLS_HTTP");
        edge(2, 102, "PRODUCES_EVENT");
        edge(4, 102, "CONSUMES_EVENT");
        edge(4, 103, "PRODUCES_EVENT");
        edge(2, 103, "CONSUMES_EVENT");
        edge(1, 104, "PRODUCES_EVENT");
        edge(5, 104, "CONSUMES_EVENT");
        edge(5, 105, "PRODUCES_EVENT");
        edge(6, 105, "CONSUMES_EVENT");
        edge(6, 106, "PRODUCES_EVENT");
        edge(4, 106, "CONSUMES_EVENT");

        var result = graph().summary(id(100));
        assertThat(result.complete()).isTrue();
        assertThat(result.services()).extracting(Service::serviceId)
                .containsExactly(id(1), id(2), id(3), id(4), id(5), id(6));
        assertThat(allPaths(graph(), 100, 3)).hasSize(1);
    }

    private List<Path> allPaths(ImpactGraph graph, int root, int target) {
        List<Path> paths = new ArrayList<>();
        String cursor = null;
        do {
            var page = graph.paths(id(root), id(target), cursor, 7);
            paths.addAll(page.paths());
            cursor = page.nextCursor();
        } while (cursor != null);
        return paths;
    }

    private ImpactGraph graph() {
        return new ImpactGraph(edges, rules);
    }

    private Edge edge(int service, int resource, String type) {
        Edge edge = new Edge(id(edges.size() + 1), id(service), id(resource), type);
        edges.add(edge);
        return edge;
    }

    private UUID id(int value) {
        return new UUID(0, value);
    }
}
