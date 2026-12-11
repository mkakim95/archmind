package kz.kazdream.archmind.impact.domain;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import kz.kazdream.archmind.impact.domain.ImpactGraph.Edge;
import kz.kazdream.archmind.impact.domain.ImpactGraph.Position;
import kz.kazdream.archmind.impact.domain.ImpactGraph.Service;
import kz.kazdream.archmind.impact.domain.ImpactGraph.Summary;
import kz.kazdream.archmind.impact.domain.ImpactGraph.Traversal;

/** Reachability over interaction types. No route collection is materialized for the service list. */
final class ImpactSummarySearch {

    private final Traversal traversal;
    private final List<Position> seeds = new ArrayList<>();
    private final Set<UUID> directServices = new HashSet<>();
    private final Map<UUID, Set<String>> roles = new HashMap<>();
    private int remainingWork;
    private boolean complete = true;

    ImpactSummarySearch(Traversal traversal, int workLimit) {
        this.traversal = traversal;
        this.remainingWork = workLimit;
        // Direct rows can be read in one pass even if transitive traversal is interrupted.
        for (Edge edge : traversal.options(null)) {
            Position seed = traversal.advance(null, edge);
            if (seed != null) {
                seeds.add(seed);
                directServices.add(seed.vertexId());
                addRole(seed);
            }
        }
    }

    Summary summarize() {
        Map<Position, Position> parents = reachable(Set.of());
        markSimpleBranches(parents);
        // Most roles already have a simple witness in the shortest-path tree. A cyclic
        // walk into another endpoint of the same service can reach a spurious role.
        // Only those disputed roles require further checks.
        for (Position position : parents.keySet()) {
            if (!complete) {
                break;
            }
            if (position.atService() && !directServices.contains(position.vertexId())
                    && !hasRole(position) && hasSimpleWitness(position, parents)) {
                addRole(position);
            }
        }
        List<Service> services = roles.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(row -> new Service(row.getKey(), List.copyOf(row.getValue()),
                        directServices.contains(row.getKey()), directServices.contains(row.getKey())))
                .toList();
        return new Summary(services, complete);
    }

    private boolean hasRole(Position position) {
        return roles.getOrDefault(position.vertexId(), Set.of()).contains(position.edge().interactionType());
    }

    private void addRole(Position position) {
        roles.computeIfAbsent(position.vertexId(), ignored -> new TreeSet<>()).add(position.edge().interactionType());
    }

    private Map<Position, Position> reachable(Set<Position> excluded) {
        Map<Position, Position> parents = new LinkedHashMap<>();
        ArrayDeque<Position> pending = new ArrayDeque<>();
        for (Position seed : seeds) {
            if (!excluded.isEmpty() && !spendWork()) {
                return parents;
            }
            if (!excluded.contains(seed)) {
                parents.put(seed, null);
                pending.add(seed);
            }
        }
        while (!pending.isEmpty()) {
            Position position = pending.remove();
            for (Edge edge : traversal.options(position)) {
                if (!spendWork()) {
                    return parents;
                }
                Position next = traversal.advance(position, edge);
                if (next != null && !excluded.contains(next) && !parents.containsKey(next)) {
                    parents.put(next, position);
                    pending.add(next);
                }
            }
        }
        return parents;
    }

    private record Visit(Position position, boolean leaving) {}

    private void markSimpleBranches(Map<Position, Position> parents) {
        Map<Position, List<Position>> children = new HashMap<>();
        ArrayDeque<Visit> pending = new ArrayDeque<>();
        for (var entry : parents.entrySet()) {
            if (entry.getValue() == null) {
                pending.push(new Visit(entry.getKey(), false));
            } else {
                children.computeIfAbsent(entry.getValue(), ignored -> new ArrayList<>()).add(entry.getKey());
            }
        }
        Set<UUID> services = new HashSet<>();
        Set<UUID> resources = new HashSet<>();
        while (!pending.isEmpty()) {
            Visit visit = pending.pop();
            Position p = visit.position();
            Set<UUID> visited = p.atService() ? services : resources;
            if (visit.leaving()) {
                visited.remove(p.vertexId());
            } else if (visited.add(p.vertexId())) {
                if (p.atService() && !directServices.contains(p.vertexId())) {
                    addRole(p);
                }
                pending.push(new Visit(p, true));
                for (Position child : children.getOrDefault(p, List.of())) {
                    pending.push(new Visit(child, false));
                }
            }
        }
    }

    /** If a walk enters a vertex twice, any simple witness omits at least one of those
     * arrivals. Search reduced graphs for one valid witness within the shared work limit. */
    private boolean hasSimpleWitness(Position end, Map<Position, Position> parents) {
        var pending = new ArrayDeque<Set<Position>>();
        Set<Position> excluded = Set.of();
        while (complete) {
            if (parents.containsKey(end)) {
                Map<UUID, Position> services = new HashMap<>();
                Map<UUID, Position> resources = new HashMap<>();
                Position p = end;
                while (p != null) {
                    if (!spendWork()) {
                        return false;
                    }
                    var visited = p.atService() ? services : resources;
                    Position duplicate = visited.put(p.vertexId(), p);
                    if (duplicate != null) {
                        pending.push(excluding(excluded, p));
                        if (!end.equals(duplicate)) {
                            pending.push(excluding(excluded, duplicate));
                        }
                        break;
                    }
                    p = parents.get(p);
                }
                if (p == null) {
                    return true;
                }
            }
            if (pending.isEmpty()) {
                return false;
            }
            excluded = pending.pop();
            parents = reachable(excluded);
        }
        return false;
    }

    private Set<Position> excluding(Set<Position> before, Position position) {
        Set<Position> result = new HashSet<>(before);
        result.add(position);
        return result;
    }

    private boolean spendWork() {
        if (remainingWork == 0) {
            complete = false;
            return false;
        }
        remainingWork--;
        return true;
    }
}
