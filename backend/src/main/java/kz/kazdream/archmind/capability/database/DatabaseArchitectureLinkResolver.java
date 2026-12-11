package kz.kazdream.archmind.capability.database;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.impact.domain.ImpactRules;
import kz.kazdream.archmind.linking.application.port.out.ArchitectureLinkResolver;
import kz.kazdream.archmind.linking.application.port.out.LinkingFactHydrator;
import kz.kazdream.archmind.linking.domain.CanonicalResource;
import kz.kazdream.archmind.linking.domain.InteractionCandidate;
import kz.kazdream.archmind.linking.domain.InteractionDraft;
import kz.kazdream.archmind.linking.domain.InteractionStatus;
import kz.kazdream.archmind.linking.domain.InteractionSupport;
import kz.kazdream.archmind.linking.domain.LinkingContext;
import kz.kazdream.archmind.linking.domain.LinkingEvidence;
import kz.kazdream.archmind.linking.domain.LinkingFactDetail;
import kz.kazdream.archmind.linking.domain.LinkingFactRequirement;
import kz.kazdream.archmind.linking.domain.LinkingNode;
import kz.kazdream.archmind.linking.domain.LinkingRelation;
import kz.kazdream.archmind.linking.domain.RequiredLinkingFacts;
import kz.kazdream.archmind.linking.domain.ResourceKind;
import org.springframework.stereotype.Component;

@Component
public final class DatabaseArchitectureLinkResolver implements ArchitectureLinkResolver, ImpactRules {

    public static final String RESOURCE_KIND = "DATA_RESOURCE";
    public static final String VERSION = "1.0.0";

    private static final String READS = "READS_TABLE";
    private static final String WRITES = "WRITES_TABLE";
    private static final String INTERACTION_EVIDENCE = "INTERACTION";
    private static final String NAMESPACE_EVIDENCE = "DATABASE_NAMESPACE";
    private static final String QUALIFIED_EVIDENCE = "QUALIFIED_TABLE";
    private static final String TABLE_NODE = "DATABASE_TABLE";
    private static final String CODE_SYMBOL_NODE = "CODE_SYMBOL";
    private static final String CONFIGURATION_KIND = "CONFIGURATION_PROPERTY";

    /**
     * A data resource is confirmed from facts of the service being reconciled
     * only, so no other service's tables or configuration are read.
     */
    private static final RequiredLinkingFacts REQUIRED_FACTS = RequiredLinkingFacts.builder()
            .nodes(
                    LinkingFactRequirement.ownOnly(LinkingFactDetail.FULL),
                    TABLE_NODE,
                    CODE_SYMBOL_NODE)
            .relations(LinkingFactRequirement.ownOnly(LinkingFactDetail.FULL), READS, WRITES)
            .build();

    @Override
    public Set<String> directInteractions() {
        return Set.of(READS, WRITES);
    }

    @Override
    public Set<Transfer> transfers() {
        return Set.of(new Transfer(WRITES, READS));
    }

    @Override
    public String name() {
        return "database";
    }

    @Override
    public String version() {
        return VERSION;
    }

    @Override
    public RequiredLinkingFacts requiredFacts() {
        return REQUIRED_FACTS;
    }

    @Override
    public List<InteractionCandidate> resolve(
            LinkingContext context, LinkingFactHydrator hydrator) {
        Map<UUID, LinkingNode> nodes = new LinkedHashMap<>();
        context.nodes().forEach(node -> nodes.put(node.id(), node));
        Map<NamespaceIdentity, List<LinkingEvidence>> namespaceEvidence =
                namespaceEvidence(context);
        Map<String, InteractionDraft> drafts = new LinkedHashMap<>();
        for (LinkingRelation relation : context.relations()) {
            if (!context.serviceId().equals(relation.serviceId())
                    || !(READS.equals(relation.type()) || WRITES.equals(relation.type()))) {
                continue;
            }
            LinkingNode tableNode = tableNode(relation, nodes);
            if (tableNode == null || !context.serviceId().equals(tableNode.serviceId())) {
                continue;
            }
            String table = text(tableNode.attributes(), "table");
            String databaseType = text(tableNode.attributes(), "databaseType");
            String database = text(tableNode.attributes(), "database");
            String schema = text(tableNode.attributes(), "schema");
            String databaseNamespace = text(tableNode.attributes(), "databaseNamespace");
            boolean schemaQualified = bool(tableNode.attributes(), "schemaQualified");
            if (table == null) {
                continue;
            }
            List<LinkingEvidence> configurationEvidence = databaseNamespace == null
                    ? List.of()
                    : namespaceEvidence.getOrDefault(
                            new NamespaceIdentity(databaseNamespace, databaseType, database), List.of());
            boolean confirmed = databaseNamespace != null
                    && databaseType != null
                    && !"UNRESOLVED".equals(databaseType)
                    && schemaQualified
                    && !configurationEvidence.isEmpty();
            String namespaceKey = confirmed
                    ? databaseNamespace
                    : (databaseNamespace == null ? "unknown" : databaseNamespace)
                            + ":unconfirmed:" + context.serviceId();
            String canonicalKey = schema == null ? table : schema + "." + table;
            CanonicalResource resource = CanonicalResource.create(
                    new ResourceKind(RESOURCE_KIND),
                    namespaceKey,
                    canonicalKey,
                    canonicalKey,
                    resourceAttributes(databaseType, database, schema, table, schemaQualified));
            String key = relation.type() + "|" + resource.id() + "|";
            InteractionDraft draft = drafts.computeIfAbsent(
                    key,
                    ignored -> new InteractionDraft(
                            resource,
                            relation.type(),
                            "",
                            confirmed ? InteractionStatus.CONFIRMED : InteractionStatus.PROBABLE));
            draft.addSupport(InteractionSupport.Kind.NODE, tableNode.id(), "TABLE");
            draft.addSupport(InteractionSupport.Kind.RELATION, relation.id(), "INTERACTION");
            draft.addEvidence(relation.evidence(), INTERACTION_EVIDENCE);
            if (schemaQualified) {
                draft.addEvidence(relation.evidence(), QUALIFIED_EVIDENCE);
            }
            if (confirmed) {
                draft.addEvidence(configurationEvidence, NAMESPACE_EVIDENCE);
            }
        }
        return drafts.values().stream()
                .map(this::interaction)
                .toList();
    }

    private InteractionCandidate interaction(InteractionDraft draft) {
        Set<String> roles = draft.status() == InteractionStatus.CONFIRMED
                ? Set.of(INTERACTION_EVIDENCE, NAMESPACE_EVIDENCE, QUALIFIED_EVIDENCE)
                : Set.of(INTERACTION_EVIDENCE);
        double confidence = draft.confidence(roles, 0.65, 0.79);
        return new InteractionCandidate(
                draft,
                confidence,
                roles,
                Map.of("direction", READS.equals(draft.interactionType())
                        ? "RESOURCE_TO_SERVICE"
                        : "SERVICE_TO_RESOURCE"));
    }

    private static Map<NamespaceIdentity, List<LinkingEvidence>> namespaceEvidence(
            LinkingContext context) {
        Map<NamespaceIdentity, Map<UUID, LinkingEvidence>> grouped = new LinkedHashMap<>();
        for (LinkingNode node : context.nodes()) {
            if (!context.serviceId().equals(node.serviceId())
                    || !CODE_SYMBOL_NODE.equals(node.type())
                    || !CONFIGURATION_KIND.equals(text(node.attributes(), "kind"))) {
                continue;
            }
            String key = text(node.attributes(), "key");
            String jdbcUrl = text(node.attributes(), "resolvedValue");
            if (key == null || !key.endsWith(".url") || jdbcUrl == null) {
                continue;
            }
            String family = DatabaseNamespace.family(jdbcUrl);
            String database = DatabaseNamespace.databaseName(jdbcUrl);
            DatabaseNamespace.fromJdbcUrl(jdbcUrl).ifPresent(namespace -> {
                NamespaceIdentity identity = new NamespaceIdentity(namespace, family, database);
                Map<UUID, LinkingEvidence> evidence = grouped.computeIfAbsent(
                        identity, ignored -> new LinkedHashMap<>());
                node.evidence().forEach(item -> evidence.putIfAbsent(item.id(), item));
            });
        }
        Map<NamespaceIdentity, List<LinkingEvidence>> result = new LinkedHashMap<>();
        grouped.forEach((identity, evidence) ->
                result.put(identity, List.copyOf(evidence.values())));
        return result;
    }

    private static LinkingNode tableNode(
            LinkingRelation relation, Map<UUID, LinkingNode> nodes) {
        LinkingNode target = nodes.get(relation.targetNodeId());
        if (target != null && TABLE_NODE.equals(target.type())) {
            return target;
        }
        LinkingNode source = nodes.get(relation.sourceNodeId());
        return source != null && TABLE_NODE.equals(source.type()) ? source : null;
    }

    private static Map<String, Object> resourceAttributes(
            String databaseType,
            String database,
            String schema,
            String table,
            boolean schemaQualified) {
        Map<String, Object> attributes = new LinkedHashMap<>();
        attributes.put("databaseType", databaseType);
        attributes.put("database", database);
        attributes.put("schema", schema);
        attributes.put("table", table);
        attributes.put("schemaQualified", schemaQualified);
        return attributes;
    }

    private static String text(Map<String, Object> attributes, String key) {
        Object value = attributes.get(key);
        return value == null || value.toString().isBlank() ? null : value.toString().strip();
    }

    private static boolean bool(Map<String, Object> attributes, String key) {
        Object value = attributes.get(key);
        return value instanceof Boolean flag ? flag : Boolean.parseBoolean(String.valueOf(value));
    }

    private record NamespaceIdentity(String namespace, String databaseType, String database) {}
}
