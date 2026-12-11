package kz.kazdream.archmind.impact.domain;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** A snapshot of the current, in-scope, confirmed interactions with stored evidence. */
public final class ImpactGraph {

    public record Edge(UUID id, UUID serviceId, UUID resourceId, String interactionType) {}
    public record Service(UUID serviceId, List<String> roles, boolean direct, boolean confirmed) {}
    public record Summary(List<Service> services, boolean complete) {}
    public record Path(List<Edge> edges, List<Integer> gapBefore) {}
    public record PathPage(List<Path> paths, String nextCursor, boolean incomplete) {}

    private static final int SUMMARY_WORK_LIMIT = 2_000_000;
    private static final int PATH_WORK_LIMIT = 20_000;
    private final Map<UUID, List<Edge>> byService = new HashMap<>();
    private final Map<UUID, List<Edge>> byResource = new HashMap<>();
    private final Set<String> direct = new HashSet<>();
    private final Map<String, Set<String>> transfers = new HashMap<>();

    public ImpactGraph(Collection<Edge> edges, Collection<ImpactRules> rules) {
        for (ImpactRules rule : rules) {
            direct.addAll(rule.directInteractions());
            for (ImpactRules.Transfer transfer : rule.transfers()) {
                transfers.computeIfAbsent(transfer.fromInteraction(), ignored -> new HashSet<>())
                        .add(transfer.toInteraction());
            }
        }
        edges.stream().sorted(Comparator.comparing(Edge::id)).forEach(edge -> {
            byService.computeIfAbsent(edge.serviceId(), ignored -> new ArrayList<>()).add(edge);
            byResource.computeIfAbsent(edge.resourceId(), ignored -> new ArrayList<>()).add(edge);
        });
    }

    public Summary summary(UUID resourceId) {
        return summary(resourceId, SUMMARY_WORK_LIMIT);
    }

    Summary summary(UUID resourceId, int workLimit) {
        return new ImpactSummarySearch(new Traversal(resourceId), workLimit).summarize();
    }

    public PathPage paths(UUID resourceId, UUID targetServiceId, String cursor, int limit) {
        return paths(resourceId, targetServiceId, cursor, limit, PATH_WORK_LIMIT);
    }

    PathPage paths(UUID resourceId, UUID targetServiceId, String cursor, int limit, int workLimit) {
        if (limit < 1 || workLimit < 1) {
            throw new IllegalArgumentException("Positive path limits are required");
        }
        return new ImpactPathSearch(new Traversal(resourceId), targetServiceId, cursor).page(limit, workLimit);
    }

    // The same interaction can be used in either direction. Its destination determines
    // both its permitted successors and the vertex that must be unique on a simple path.
    record Position(Edge edge, boolean atService) {
        UUID vertexId() {
            return atService ? edge.serviceId() : edge.resourceId();
        }
    }

    final class Traversal {
        private final UUID root;

        Traversal(UUID root) {
            this.root = root;
        }

        List<Edge> options(Position position) {
            if (position == null) {
                return byResource.getOrDefault(root, List.of());
            }
            return position.atService()
                    ? byService.get(position.edge().serviceId())
                    : byResource.get(position.edge().resourceId());
        }

        Position advance(Position previous, Edge edge) {
            if (previous == null) {
                return direct.contains(edge.interactionType()) ? new Position(edge, true) : null;
            }
            Edge incoming = previous.edge();
            if (previous.atService()) {
                if (edge.resourceId().equals(root) || edge.resourceId().equals(incoming.resourceId())
                        || !transfers.containsKey(edge.interactionType())) {
                    return null;
                }
                return new Position(edge, false);
            }
            if (incoming.serviceId().equals(edge.serviceId())
                    || !transfers.get(incoming.interactionType()).contains(edge.interactionType())) {
                return null;
            }
            return new Position(edge, true);
        }

        List<Edge> reverseOptions(Position position, UUID target) {
            if (position != null) {
                return options(position);
            }
            // Show confirmed direct explanations before alternatives through other services.
            return byService.getOrDefault(target, List.of()).stream()
                    .sorted(Comparator.comparing(edge -> !root.equals(edge.resourceId())))
                    .toList();
        }

        Position retreat(Position previous, Edge edge, UUID target) {
            // Work backwards from this service so a large unrelated downstream DAG is
            // never enumerated merely to finish the last page of a direct consumer.
            if (previous != null && !previous.atService()) {
                Edge receiver = previous.edge();
                if (target.equals(edge.serviceId()) || receiver.serviceId().equals(edge.serviceId())
                        || !transfers.getOrDefault(edge.interactionType(), Set.of())
                                .contains(receiver.interactionType())) {
                    return null;
                }
                return new Position(edge, true);
            }
            if ((edge.resourceId().equals(root) && !direct.contains(edge.interactionType()))
                    || (previous != null && previous.edge().resourceId().equals(edge.resourceId()))) {
                return null;
            }
            return new Position(edge, false);
        }

        boolean atRoot(Position position) {
            return !position.atService() && root.equals(position.vertexId());
        }
    }
}
