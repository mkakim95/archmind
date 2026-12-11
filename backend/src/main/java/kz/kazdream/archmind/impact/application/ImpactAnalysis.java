package kz.kazdream.archmind.impact.application;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import kz.kazdream.archmind.impact.application.ImpactReadPort.Evidence;
import kz.kazdream.archmind.impact.application.ImpactReadPort.NameMatch;
import kz.kazdream.archmind.impact.application.ImpactReadPort.Resource;
import kz.kazdream.archmind.impact.domain.ImpactGraph;
import kz.kazdream.archmind.impact.domain.ImpactRules;
import kz.kazdream.archmind.linking.application.port.out.ProjectionReadinessQueryPort;
import kz.kazdream.archmind.linking.application.port.out.ProjectionReadinessQueryPort.ProjectionStatus;
import kz.kazdream.archmind.linking.domain.ProjectionAvailability;
import kz.kazdream.archmind.linking.domain.StableHash;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class ImpactAnalysis {
    private final ImpactReadPort store;
    private final ProjectionReadinessQueryPort readiness;
    private final List<ImpactRules> rules;

    public ImpactAnalysis(ImpactReadPort store, ProjectionReadinessQueryPort readiness, List<ImpactRules> rules) {
        this.store = store;
        this.readiness = readiness;
        this.rules = List.copyOf(rules);
    }

    public Resolution resolve(UUID serviceId, Collection<UUID> factIds) {
        if (factIds.isEmpty() || factIds.stream().anyMatch(Objects::isNull)) {
            throw badRequest("Select a source fact");
        }
        Map<UUID, String> active = store.activeServices();
        if (!active.containsKey(serviceId)) {
            throw notFound();
        }
        Scope scope = scope(Map.of(serviceId, active.get(serviceId)));
        if (!scope.ready().contains(serviceId)) {
            return new Resolution(List.of(), scope.coverage().skipped().getFirst().reason());
        }
        var resources = store.resolve(serviceId, factIds);
        return new Resolution(resources, resources.isEmpty() ? "NO_SUPPORTED_INTERACTION" : null);
    }

    public Result analyze(UUID resourceId, String cursor, int limit) {
        validateLimit(limit);
        Map<UUID, String> services = store.activeServices();
        Scope scope = scope(services);
        String revision = revision(resourceId, services.keySet(), scope);
        int offset = offset(cursor, revision);
        Resource resource = store.resource(resourceId, services.keySet()).orElseThrow(ImpactAnalysis::notFound);
        var graph = new ImpactGraph(store.edges(scope.ready()), rules);
        var summary = graph.summary(resourceId);
        List<Row> rows = summary.services().stream()
                .map(service -> new Row(service.serviceId(), services.get(service.serviceId()), service.roles(),
                        service.direct(), status(service.confirmed())))
                .sorted(Comparator.comparing(Row::direct).reversed()
                        .thenComparing(Row::serviceName, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(Row::serviceId))
                .toList();
        if (offset > rows.size()) {
            throw badRequest("Invalid service cursor");
        }
        int end = offset + Math.min(limit, rows.size() - offset);
        return new Result(resource, revision, summary.complete(), scope.coverage(), rows.subList(offset, end),
                store.nameMatches(resourceId, scope.ready()), end < rows.size() ? revision + "." + end : null);
    }

    public Paths paths(UUID resourceId, UUID serviceId, String expectedRevision, String cursor, int limit) {
        validateLimit(limit);
        Map<UUID, String> services = store.activeServices();
        Scope scope = scope(services);
        if (!revision(resourceId, services.keySet(), scope).equals(expectedRevision)) {
            throw changed();
        }
        if (!scope.ready().contains(serviceId) || store.resource(resourceId, services.keySet()).isEmpty()) {
            throw notFound();
        }
        var graph = new ImpactGraph(store.edges(scope.ready()), rules);
        ImpactGraph.PathPage page;
        try {
            page = graph.paths(resourceId, serviceId, cursor, limit);
        } catch (IllegalArgumentException invalidCursor) {
            throw badRequest("Invalid path cursor");
        }
        var ids = page.paths().stream().flatMap(path -> path.edges().stream()).map(ImpactGraph.Edge::id)
                .collect(Collectors.toSet());
        var details = store.steps(ids, scope.ready());
        List<Path> paths = page.paths().stream().map(path -> render(path, details)).toList();
        return new Paths(paths, page.nextCursor(), page.incomplete());
    }

    private Scope scope(Map<UUID, String> services) {
        var statuses = readiness.statuses(services.keySet());
        Set<UUID> ready = new HashSet<>();
        for (var entry : statuses.entrySet()) {
            if (entry.getValue().availability() == ProjectionAvailability.READY) {
                ready.add(entry.getKey());
            }
        }
        Set<UUID> unsupported = store.unsupportedServices(ready);
        ready.removeAll(unsupported);
        List<Skipped> skipped = new ArrayList<>();
        services.forEach((id, name) -> {
            if (!ready.contains(id)) {
                ProjectionStatus status = statuses.get(id);
                String reason = status == null ? "NOT_BUILT" : status.availability().name();
                skipped.add(new Skipped(id, name, unsupported.contains(id) ? "UNSUPPORTED" : reason));
            }
        });
        skipped.sort(Comparator.comparing(Skipped::serviceName).thenComparing(Skipped::serviceId));
        return new Scope(ready, new Coverage(services.size(), ready.size(), List.copyOf(skipped)));
    }

    private String revision(UUID resourceId, Set<UUID> scope, Scope snapshot) {
        String skipped = snapshot.coverage().skipped().stream()
                .map(s -> s.serviceId() + ":" + s.reason()).collect(Collectors.joining(","));
        return StableHash.sha256(resourceId + "|" + store.revision(scope) + "|" + skipped);
    }

    private static Path render(ImpactGraph.Path path, Map<UUID, ImpactReadPort.Step> details) {
        var steps = new ArrayList<Step>(path.edges().size());
        var gaps = Set.copyOf(path.gapBefore());
        for (var edge : path.edges()) {
            var detail = details.get(edge.id());
            if (detail == null || detail.evidence().isEmpty()) {
                throw changed();
            }
            steps.add(new Step(detail.serviceId(), detail.serviceName(), detail.resource().id(),
                    detail.resource().displayName(), detail.interactionType(), gaps.contains(steps.size()),
                    detail.evidence()));
        }
        return new Path(status(gaps.isEmpty()), List.copyOf(steps));
    }

    private static int offset(String cursor, String revision) {
        if (cursor == null) {
            return 0;
        }
        if (!cursor.matches("[a-f0-9]{64}\\.[0-9]{1,9}")) {
            throw badRequest("Invalid service cursor");
        }
        if (!cursor.startsWith(revision + ".")) {
            throw changed();
        }
        return Integer.parseInt(cursor.substring(revision.length() + 1));
    }

    private static void validateLimit(int limit) {
        if (limit < 1 || limit > 100) {
            throw badRequest("Page size must be between 1 and 100");
        }
    }

    private static String status(boolean confirmed) {
        return confirmed ? "CONFIRMED" : "CANDIDATE";
    }

    private static ResponseStatusException changed() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "The index changed. Refresh the analysis.");
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Resource or service unavailable");
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private record Scope(Set<UUID> ready, Coverage coverage) {}
    public record Resolution(List<Resource> resources, String reason) {}
    public record Skipped(UUID serviceId, String serviceName, String reason) {}
    public record Coverage(int total, int ready, List<Skipped> skipped) {}
    public record Row(UUID serviceId, String serviceName, List<String> roles, boolean direct, String status) {}
    public record Result(Resource resource, String revision, boolean complete, Coverage coverage, List<Row> services,
                         List<NameMatch> matches, String nextCursor) {}
    public record Step(UUID serviceId, String serviceName, UUID resourceId, String resourceName,
                       String interactionType, boolean gapBefore, List<Evidence> evidence) {}
    public record Path(String status, List<Step> steps) {}
    public record Paths(List<Path> paths, String nextCursor, boolean truncated) {}
}
