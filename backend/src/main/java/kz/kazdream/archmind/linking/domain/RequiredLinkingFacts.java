package kz.kazdream.archmind.linking.domain;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;

/**
 * Fact families a capability resolver reads from the knowledge store, declared
 * as generic node and relation types with the breadth and the detail each type
 * is needed at.
 *
 * <p>The declaration keeps a fact query proportional to what resolvers actually
 * consume: how far it reaches ({@link LinkingFactBand}) and how much of each
 * fact it materializes ({@link LinkingFactDetail}). It never names a repository,
 * service, or business entity: a new analyzer widens the query by declaring
 * another generic type, not by changing the query itself.
 */
public record RequiredLinkingFacts(
        Map<String, LinkingFactRequirement> nodeTypes,
        Map<String, LinkingFactRequirement> relationTypes) {

    private static final RequiredLinkingFacts NONE =
            new RequiredLinkingFacts(Map.of(), Map.of());

    public RequiredLinkingFacts {
        nodeTypes = normalized(nodeTypes);
        relationTypes = normalized(relationTypes);
    }

    /** A resolver that reads no stored facts. */
    public static RequiredLinkingFacts none() {
        return NONE;
    }

    public static Builder builder() {
        return new Builder();
    }

    /** Union of two declarations, keeping the widest detail requested per band. */
    public RequiredLinkingFacts merge(RequiredLinkingFacts other) {
        if (other == null) {
            throw new IllegalArgumentException("required linking facts must not be null");
        }
        if (other.isEmpty()) {
            return this;
        }
        if (isEmpty()) {
            return other;
        }
        return new RequiredLinkingFacts(
                merged(nodeTypes, other.nodeTypes()),
                merged(relationTypes, other.relationTypes()));
    }

    public boolean isEmpty() {
        return nodeTypes.isEmpty() && relationTypes.isEmpty();
    }

    public LinkingFactRequirement nodeRequirement(String type) {
        return nodeTypes.getOrDefault(type, LinkingFactRequirement.none());
    }

    public LinkingFactRequirement relationRequirement(String type) {
        return relationTypes.getOrDefault(type, LinkingFactRequirement.none());
    }

    /** Node types requested in this band at exactly this detail, in stable order. */
    public Set<String> nodeTypes(LinkingFactBand band, LinkingFactDetail detail) {
        return typesAt(nodeTypes, band, detail);
    }

    /** Relation types requested in this band at exactly this detail, in stable order. */
    public Set<String> relationTypes(LinkingFactBand band, LinkingFactDetail detail) {
        return typesAt(relationTypes, band, detail);
    }

    /** Node types read in this band at any detail, in stable order. */
    public Set<String> nodeTypes(LinkingFactBand band) {
        return typesRead(nodeTypes, band);
    }

    /** Relation types read in this band at any detail, in stable order. */
    public Set<String> relationTypes(LinkingFactBand band) {
        return typesRead(relationTypes, band);
    }

    /** Every declared node type, whichever band asked for it, in stable order. */
    public Set<String> declaredNodeTypes() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(nodeTypes.keySet()));
    }

    /** Every declared relation type, whichever band asked for it, in stable order. */
    public Set<String> declaredRelationTypes() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(relationTypes.keySet()));
    }

    /**
     * Whether any declaration reaches beyond the service being reconciled. A
     * declaration that does not lets the fact query skip the installation-wide
     * service catalog entirely.
     */
    public boolean readsPeers() {
        return !nodeTypes(LinkingFactBand.PEERS).isEmpty()
                || !relationTypes(LinkingFactBand.PEERS).isEmpty();
    }

    private static Set<String> typesAt(
            Map<String, LinkingFactRequirement> declared,
            LinkingFactBand band,
            LinkingFactDetail detail) {
        if (detail == null) {
            throw new IllegalArgumentException("linking fact detail must not be null");
        }
        return select(declared, requirement -> requirement.detail(band) == detail);
    }

    private static Set<String> typesRead(
            Map<String, LinkingFactRequirement> declared, LinkingFactBand band) {
        return select(declared, requirement -> requirement.reads(band));
    }

    private static Set<String> select(
            Map<String, LinkingFactRequirement> declared,
            Predicate<LinkingFactRequirement> selector) {
        Set<String> types = new LinkedHashSet<>();
        declared.forEach((type, requirement) -> {
            if (selector.test(requirement)) {
                types.add(type);
            }
        });
        return Collections.unmodifiableSet(types);
    }

    private static Map<String, LinkingFactRequirement> merged(
            Map<String, LinkingFactRequirement> left,
            Map<String, LinkingFactRequirement> right) {
        Map<String, LinkingFactRequirement> union = new TreeMap<>(left);
        right.forEach((type, requirement) ->
                union.merge(type, requirement, LinkingFactRequirement::widest));
        return union;
    }

    private static Map<String, LinkingFactRequirement> normalized(
            Map<String, LinkingFactRequirement> declared) {
        if (declared == null) {
            throw new IllegalArgumentException("declared linking fact types must not be null");
        }
        Map<String, LinkingFactRequirement> normalized = new TreeMap<>();
        declared.forEach((type, requirement) -> {
            LinkingFactRequirement required = requireRequirement(requirement);
            if (!required.isEmpty()) {
                normalized.merge(requireType(type), required, LinkingFactRequirement::widest);
            }
        });
        return Collections.unmodifiableMap(normalized);
    }

    private static String requireType(String type) {
        if (type == null || type.isBlank()) {
            throw new IllegalArgumentException("declared linking fact type must not be blank");
        }
        return type.strip();
    }

    private static LinkingFactRequirement requireRequirement(LinkingFactRequirement requirement) {
        if (requirement == null) {
            throw new IllegalArgumentException("declared linking fact requirement must not be null");
        }
        return requirement;
    }

    public static final class Builder {

        private final Map<String, LinkingFactRequirement> nodeTypes = new TreeMap<>();
        private final Map<String, LinkingFactRequirement> relationTypes = new TreeMap<>();

        private Builder() {}

        public Builder nodes(LinkingFactRequirement requirement, String... types) {
            declare(nodeTypes, requirement, types);
            return this;
        }

        public Builder relations(LinkingFactRequirement requirement, String... types) {
            declare(relationTypes, requirement, types);
            return this;
        }

        public RequiredLinkingFacts build() {
            return new RequiredLinkingFacts(nodeTypes, relationTypes);
        }

        private static void declare(
                Map<String, LinkingFactRequirement> target,
                LinkingFactRequirement requirement,
                String... types) {
            if (types == null) {
                throw new IllegalArgumentException("declared linking fact types must not be null");
            }
            for (String type : types) {
                target.merge(
                        requireType(type),
                        requireRequirement(requirement),
                        LinkingFactRequirement::widest);
            }
        }
    }
}
