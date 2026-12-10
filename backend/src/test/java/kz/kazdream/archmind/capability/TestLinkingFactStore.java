package kz.kazdream.archmind.capability;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import kz.kazdream.archmind.linking.application.port.out.LinkingFactAccess;
import kz.kazdream.archmind.linking.application.port.out.LinkingFactHydrator;
import kz.kazdream.archmind.linking.domain.LinkingContext;
import kz.kazdream.archmind.linking.domain.LinkingFactBand;
import kz.kazdream.archmind.linking.domain.LinkingFactDetail;
import kz.kazdream.archmind.linking.domain.LinkingFacts;
import kz.kazdream.archmind.linking.domain.LinkingNode;
import kz.kazdream.archmind.linking.domain.LinkingNodeIdentity;
import kz.kazdream.archmind.linking.domain.LinkingRelation;
import kz.kazdream.archmind.linking.domain.LinkingRelationIdentity;
import kz.kazdream.archmind.linking.domain.LinkingService;
import kz.kazdream.archmind.linking.domain.RequiredLinkingFacts;

/**
 * An in-memory knowledge store that answers a declaration the way the fact query
 * does, and records what was asked for.
 *
 * <p>Recording the requests is the point: a resolver's cost is part of its
 * behavior, so a test can state which peers a service had to read and which facts
 * it had to hydrate, not only which interactions came out.
 */
public final class TestLinkingFactStore {

    private final List<LinkingService> services;
    private final List<LinkingNode> nodes;
    private final List<LinkingRelation> relations;
    private final Set<UUID> unsupported = new LinkedHashSet<>();
    private final Set<UUID> hidden = new LinkedHashSet<>();
    private final List<Set<UUID>> peerRequests = new ArrayList<>();
    private final List<Set<UUID>> hydrationRequests = new ArrayList<>();

    TestLinkingFactStore(
            List<LinkingService> services,
            List<LinkingNode> nodes,
            List<LinkingRelation> relations) {
        this.services = List.copyOf(services);
        this.nodes = List.copyOf(nodes);
        this.relations = List.copyOf(relations);
    }

    /**
     * Simulates evidence retired between matching and hydration: the fact is still
     * readable, but nothing supports it any more.
     */
    public TestLinkingFactStore losingSupportOf(UUID... factIds) {
        unsupported.addAll(List.of(factIds));
        return this;
    }

    /**
     * Simulates a fact that stopped being readable between matching and hydration:
     * it is still in the index a resolver matched against, but no longer in the
     * store when its sources are asked for.
     */
    public TestLinkingFactStore losingAfterMatch(UUID... factIds) {
        hidden.addAll(List.of(factIds));
        return this;
    }

    /** Service identifiers each {@code peers} call asked for, in order. */
    public List<Set<UUID>> peerRequests() {
        return List.copyOf(peerRequests);
    }

    /** Fact identifiers each {@code hydrate} call asked for, in order. */
    public List<Set<UUID>> hydrationRequests() {
        return List.copyOf(hydrationRequests);
    }

    public LinkingFactAccess access(UUID serviceId, RequiredLinkingFacts required) {
        LinkingContext context = new LinkingContext(
                serviceId,
                TestLinkingFacts.id("commit:" + serviceId),
                "a".repeat(40),
                required.readsPeers()
                        ? services
                        : services.stream()
                                .filter(service -> serviceId.equals(service.id()))
                                .toList(),
                slice(required, LinkingFactBand.OWN, serviceId::equals));
        return new LinkingFactAccess(context, hydrator(serviceId, required));
    }

    private LinkingFactHydrator hydrator(UUID serviceId, RequiredLinkingFacts required) {
        return new LinkingFactHydrator() {

            @Override
            public LinkingFacts peers(Set<UUID> serviceIds) {
                Set<UUID> requested = new LinkedHashSet<>(serviceIds);
                peerRequests.add(Set.copyOf(requested));
                return slice(
                        required,
                        LinkingFactBand.PEERS,
                        candidate -> !serviceId.equals(candidate) && requested.contains(candidate));
            }

            @Override
            public LinkingFacts hydrate(Set<UUID> nodeIds, Set<UUID> relationIds) {
                Set<UUID> requested = new LinkedHashSet<>(nodeIds);
                requested.addAll(relationIds);
                hydrationRequests.add(Set.copyOf(requested));
                List<LinkingNode> hydratedNodes = nodes.stream()
                        .filter(node -> nodeIds.contains(node.id()))
                        .filter(node -> !hidden.contains(node.id()))
                        .filter(node -> required.declaredNodeTypes().contains(node.type()))
                        .map(TestLinkingFactStore.this::supported)
                        .toList();
                List<LinkingRelation> hydratedRelations = relations.stream()
                        .filter(relation -> relationIds.contains(relation.id()))
                        .filter(relation -> !hidden.contains(relation.id()))
                        .filter(relation ->
                                required.declaredRelationTypes().contains(relation.type()))
                        .map(TestLinkingFactStore.this::supported)
                        .toList();
                return new LinkingFacts(
                        hydratedNodes, hydratedRelations, List.of(), List.of());
            }
        };
    }

    private LinkingFacts slice(
            RequiredLinkingFacts required, LinkingFactBand band, Predicate<UUID> owners) {
        List<LinkingNode> fullNodes = new ArrayList<>();
        List<LinkingNodeIdentity> nodeIndex = new ArrayList<>();
        for (LinkingNode node : nodes) {
            if (!owners.test(node.serviceId())) {
                continue;
            }
            LinkingFactDetail detail = required.nodeRequirement(node.type()).detail(band);
            if (detail == LinkingFactDetail.FULL) {
                fullNodes.add(supported(node));
            } else if (detail == LinkingFactDetail.IDENTITY) {
                nodeIndex.add(node.identity());
            }
        }
        List<LinkingRelation> fullRelations = new ArrayList<>();
        List<LinkingRelationIdentity> relationIndex = new ArrayList<>();
        for (LinkingRelation relation : relations) {
            if (!owners.test(relation.serviceId())) {
                continue;
            }
            LinkingFactDetail detail = required.relationRequirement(relation.type()).detail(band);
            if (detail == LinkingFactDetail.FULL) {
                fullRelations.add(supported(relation));
            } else if (detail == LinkingFactDetail.IDENTITY) {
                relationIndex.add(relation.identity());
            }
        }
        return new LinkingFacts(fullNodes, fullRelations, nodeIndex, relationIndex);
    }

    private LinkingNode supported(LinkingNode node) {
        return unsupported.contains(node.id())
                ? new LinkingNode(
                        node.id(),
                        node.serviceId(),
                        node.type(),
                        node.stableKey(),
                        node.displayName(),
                        node.attributes(),
                        List.of())
                : node;
    }

    private LinkingRelation supported(LinkingRelation relation) {
        return unsupported.contains(relation.id())
                ? new LinkingRelation(
                        relation.id(),
                        relation.serviceId(),
                        relation.sourceNodeId(),
                        relation.targetNodeId(),
                        relation.type(),
                        relation.attributes(),
                        List.of())
                : relation;
    }
}
