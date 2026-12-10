package kz.kazdream.archmind.capability;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.linking.application.port.out.ArchitectureLinkResolver;
import kz.kazdream.archmind.linking.application.port.out.LinkingFactAccess;
import kz.kazdream.archmind.linking.application.port.out.LinkingFactHydrator;
import kz.kazdream.archmind.linking.domain.DeterministicUuid;
import kz.kazdream.archmind.linking.domain.LinkingContext;
import kz.kazdream.archmind.linking.domain.LinkingEvidence;
import kz.kazdream.archmind.linking.domain.LinkingFactBand;
import kz.kazdream.archmind.linking.domain.LinkingFactDetail;
import kz.kazdream.archmind.linking.domain.LinkingFacts;
import kz.kazdream.archmind.linking.domain.LinkingNode;
import kz.kazdream.archmind.linking.domain.LinkingNodeIdentity;
import kz.kazdream.archmind.linking.domain.LinkingRelation;
import kz.kazdream.archmind.linking.domain.LinkingRelationIdentity;
import kz.kazdream.archmind.linking.domain.LinkingService;
import kz.kazdream.archmind.linking.domain.RequiredLinkingFacts;
import kz.kazdream.archmind.linking.domain.ResolvedInteraction;

public final class TestLinkingFacts {

    private static final UUID TEST_NAMESPACE =
            UUID.fromString("27bf4cf2-20de-5c99-a875-633f7666f9ed");

    /** Reads no facts, for a resolver that never reaches past its own service. */
    private static final LinkingFactHydrator NO_PEERS = new LinkingFactHydrator() {

        @Override
        public LinkingFacts peers(Set<UUID> serviceIds) {
            return LinkingFacts.empty();
        }

        @Override
        public LinkingFacts hydrate(Set<UUID> nodeIds, Set<UUID> relationIds) {
            return LinkingFacts.empty();
        }
    };

    private TestLinkingFacts() {}

    public static UUID id(String name) {
        return DeterministicUuid.v5(TEST_NAMESPACE, name);
    }

    public static LinkingService service(UUID id, String name, String... aliases) {
        return new LinkingService(id, "service:" + id, name, Set.of(aliases));
    }

    public static LinkingEvidence evidence(UUID serviceId, String name) {
        return new LinkingEvidence(
                id("evidence:" + serviceId + ":" + name),
                serviceId,
                id("repository:" + serviceId),
                "repository-" + serviceId,
                "GITLAB",
                "https://git.example.test/arbitrary/" + serviceId + ".git",
                "src/arbitrary/" + name + ".txt",
                3,
                7,
                "a".repeat(40),
                "synthetic-capability",
                "1.0.0",
                1.0);
    }

    public static LinkingNode node(
            UUID serviceId,
            String name,
            String type,
            Map<String, Object> attributes,
            LinkingEvidence evidence) {
        return new LinkingNode(
                id("node:" + serviceId + ":" + name),
                serviceId,
                type,
                "node:" + name,
                name,
                attributes,
                List.of(evidence));
    }

    public static LinkingRelation relation(
            UUID serviceId,
            String name,
            UUID sourceNodeId,
            UUID targetNodeId,
            String type,
            Map<String, Object> attributes,
            LinkingEvidence evidence) {
        return new LinkingRelation(
                id("relation:" + serviceId + ":" + name),
                serviceId,
                sourceNodeId,
                targetNodeId,
                type,
                attributes,
                List.of(evidence));
    }

    /** A knowledge store that hands out facts the way the fact query does. */
    public static TestLinkingFactStore store(
            List<LinkingService> services,
            List<LinkingNode> nodes,
            List<LinkingRelation> relations) {
        return new TestLinkingFactStore(services, nodes, relations);
    }

    public static LinkingContext context(
            UUID serviceId,
            List<LinkingService> services,
            List<LinkingNode> nodes,
            List<LinkingRelation> relations) {
        return new LinkingContext(
                serviceId,
                id("commit:" + serviceId),
                "a".repeat(40),
                services,
                new LinkingFacts(nodes, relations, List.of(), List.of()));
    }

    public static List<ResolvedInteraction> resolvedInteractions(
            ArchitectureLinkResolver resolver, LinkingContext context) {
        return resolvedInteractions(resolver, new LinkingFactAccess(context, NO_PEERS));
    }

    public static List<ResolvedInteraction> resolvedInteractions(
            ArchitectureLinkResolver resolver, LinkingFactAccess access) {
        return resolver.resolve(access.context(), access.hydrator()).stream()
                .map(candidate -> candidate.toResolvedInteraction(
                        access.context().serviceId(), resolver.name(), resolver.version()))
                .sorted(Comparator.comparing(ResolvedInteraction::stableKey))
                .toList();
    }

    /**
     * Narrows stored facts to what a declaration makes visible in the context the
     * way the fact query does, so a resolver test can prove it reads nothing it
     * failed to declare: its own service only, at the declared detail.
     */
    public static LinkingContext declared(LinkingContext context, RequiredLinkingFacts required) {
        List<LinkingNode> nodes = new ArrayList<>();
        List<LinkingNodeIdentity> nodeIndex = new ArrayList<>();
        for (LinkingNode node : context.nodes()) {
            if (!context.serviceId().equals(node.serviceId())) {
                continue;
            }
            LinkingFactDetail detail =
                    required.nodeRequirement(node.type()).detail(LinkingFactBand.OWN);
            if (detail == LinkingFactDetail.FULL) {
                nodes.add(node);
            } else if (detail == LinkingFactDetail.IDENTITY) {
                nodeIndex.add(node.identity());
            }
        }
        List<LinkingRelation> relations = new ArrayList<>();
        List<LinkingRelationIdentity> relationIndex = new ArrayList<>();
        for (LinkingRelation relation : context.relations()) {
            if (!context.serviceId().equals(relation.serviceId())) {
                continue;
            }
            LinkingFactDetail detail =
                    required.relationRequirement(relation.type()).detail(LinkingFactBand.OWN);
            if (detail == LinkingFactDetail.FULL) {
                relations.add(relation);
            } else if (detail == LinkingFactDetail.IDENTITY) {
                relationIndex.add(relation.identity());
            }
        }
        return new LinkingContext(
                context.serviceId(),
                context.indexedCommitId(),
                context.commitSha(),
                context.services(),
                new LinkingFacts(nodes, relations, nodeIndex, relationIndex));
    }
}
