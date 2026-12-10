package kz.kazdream.archmind.linking.infrastructure.persistence;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import kz.kazdream.archmind.linking.application.port.out.LinkingFactHydrator;
import kz.kazdream.archmind.linking.domain.LinkingFactBand;
import kz.kazdream.archmind.linking.domain.LinkingFactDetail;
import kz.kazdream.archmind.linking.domain.LinkingFacts;
import kz.kazdream.archmind.linking.domain.RequiredLinkingFacts;
import kz.kazdream.archmind.linking.infrastructure.persistence.LinkingFactReader.NodeRow;
import kz.kazdream.archmind.linking.infrastructure.persistence.LinkingFactReader.RelationRow;

/**
 * Reads the facts of other services on demand, narrowed to the peers a resolver
 * referenced and to the declaration it was opened with.
 */
final class JdbcLinkingFactHydrator implements LinkingFactHydrator {

    private static final String PEER_NODES = """
            node.service_id <> :serviceId
              AND node.service_id IN (:peerServiceIds)
              AND node.node_type IN (:nodeTypes)""";

    private static final String PEER_RELATIONS = """
            relation.service_id <> :serviceId
              AND relation.service_id IN (:peerServiceIds)
              AND relation.relation_type IN (:relationTypes)""";

    private static final String NODES_BY_ID =
            "node.id IN (:nodeIds) AND node.node_type IN (:nodeTypes)";

    private static final String RELATIONS_BY_ID =
            "relation.id IN (:relationIds) AND relation.relation_type IN (:relationTypes)";

    private final LinkingFactReader reader;
    private final UUID serviceId;
    private final RequiredLinkingFacts required;

    JdbcLinkingFactHydrator(
            LinkingFactReader reader, UUID serviceId, RequiredLinkingFacts required) {
        this.reader = reader;
        this.serviceId = serviceId;
        this.required = required;
    }

    @Override
    public LinkingFacts peers(Set<UUID> serviceIds) {
        Set<UUID> peerServiceIds = identifiers(serviceIds).stream()
                .filter(candidate -> !serviceId.equals(candidate))
                .collect(Collectors.toCollection(LinkedHashSet::new));
        if (peerServiceIds.isEmpty()) {
            return LinkingFacts.empty();
        }
        Set<String> nodeTypes = required.nodeTypes(LinkingFactBand.PEERS);
        Set<String> relationTypes = required.relationTypes(LinkingFactBand.PEERS);
        List<NodeRow> nodeRows = new ArrayList<>();
        List<RelationRow> relationRows = new ArrayList<>();
        for (List<UUID> batch : batches(peerServiceIds)) {
            if (!nodeTypes.isEmpty()) {
                nodeRows.addAll(reader.nodes(PEER_NODES, statement -> statement
                        .param("serviceId", serviceId)
                        .param("peerServiceIds", batch)
                        .param("nodeTypes", nodeTypes)));
            }
            if (!relationTypes.isEmpty()) {
                relationRows.addAll(reader.relations(PEER_RELATIONS, statement -> statement
                        .param("serviceId", serviceId)
                        .param("peerServiceIds", batch)
                        .param("relationTypes", relationTypes)));
            }
        }
        Predicate<NodeRow> fullNode = row ->
                required.nodeRequirement(row.type()).detail(LinkingFactBand.PEERS)
                        == LinkingFactDetail.FULL;
        Predicate<RelationRow> fullRelation = row ->
                required.relationRequirement(row.type()).detail(LinkingFactBand.PEERS)
                        == LinkingFactDetail.FULL;
        return reader.assemble(
                nodeRows.stream().filter(fullNode).toList(),
                nodeRows.stream().filter(fullNode.negate()).toList(),
                relationRows.stream().filter(fullRelation).toList(),
                relationRows.stream().filter(fullRelation.negate()).toList());
    }

    @Override
    public LinkingFacts hydrate(Set<UUID> nodeIds, Set<UUID> relationIds) {
        Set<UUID> nodes = identifiers(nodeIds);
        Set<UUID> relations = identifiers(relationIds);
        if (nodes.isEmpty() && relations.isEmpty()) {
            return LinkingFacts.empty();
        }
        Set<String> nodeTypes = required.declaredNodeTypes();
        Set<String> relationTypes = required.declaredRelationTypes();
        List<NodeRow> nodeRows = new ArrayList<>();
        List<RelationRow> relationRows = new ArrayList<>();
        if (!nodeTypes.isEmpty()) {
            for (List<UUID> batch : batches(nodes)) {
                nodeRows.addAll(reader.nodes(NODES_BY_ID, statement -> statement
                        .param("nodeIds", batch)
                        .param("nodeTypes", nodeTypes)));
            }
        }
        if (!relationTypes.isEmpty()) {
            for (List<UUID> batch : batches(relations)) {
                relationRows.addAll(reader.relations(RELATIONS_BY_ID, statement -> statement
                        .param("relationIds", batch)
                        .param("relationTypes", relationTypes)));
            }
        }
        return reader.assemble(nodeRows, List.of(), relationRows, List.of());
    }

    private static Set<UUID> identifiers(Collection<UUID> identifiers) {
        if (identifiers == null) {
            return Set.of();
        }
        Set<UUID> present = new LinkedHashSet<>(identifiers);
        present.remove(null);
        return present;
    }

    private static List<List<UUID>> batches(Collection<UUID> identifiers) {
        List<UUID> all = List.copyOf(identifiers);
        List<List<UUID>> batches = new ArrayList<>();
        for (int start = 0; start < all.size(); start += LinkingFactReader.ID_BATCH_SIZE) {
            batches.add(all.subList(
                    start, Math.min(start + LinkingFactReader.ID_BATCH_SIZE, all.size())));
        }
        return batches;
    }
}
