package kz.kazdream.archmind.linking.domain;

import java.util.ArrayList;
import java.util.List;

/**
 * A slice of stored facts at the detail it was declared at: facts read in full
 * carry their evidence, facts read as an index carry identity only.
 */
public record LinkingFacts(
        List<LinkingNode> nodes,
        List<LinkingRelation> relations,
        List<LinkingNodeIdentity> nodeIndex,
        List<LinkingRelationIdentity> relationIndex) {

    private static final LinkingFacts EMPTY =
            new LinkingFacts(List.of(), List.of(), List.of(), List.of());

    public LinkingFacts {
        nodes = List.copyOf(nodes);
        relations = List.copyOf(relations);
        nodeIndex = List.copyOf(nodeIndex);
        relationIndex = List.copyOf(relationIndex);
    }

    public static LinkingFacts empty() {
        return EMPTY;
    }

    /**
     * Every node in the slice as an identity, whichever detail it was read at,
     * so building a lookup index does not depend on the declaration.
     */
    public List<LinkingNodeIdentity> nodeIdentities() {
        List<LinkingNodeIdentity> identities = new ArrayList<>(nodeIndex.size() + nodes.size());
        identities.addAll(nodeIndex);
        nodes.forEach(node -> identities.add(node.identity()));
        return List.copyOf(identities);
    }

    /** Every relation in the slice as an identity. See {@link #nodeIdentities()}. */
    public List<LinkingRelationIdentity> relationIdentities() {
        List<LinkingRelationIdentity> identities =
                new ArrayList<>(relationIndex.size() + relations.size());
        identities.addAll(relationIndex);
        relations.forEach(relation -> identities.add(relation.identity()));
        return List.copyOf(identities);
    }

    public boolean isEmpty() {
        return nodes.isEmpty() && relations.isEmpty()
                && nodeIndex.isEmpty() && relationIndex.isEmpty();
    }
}
