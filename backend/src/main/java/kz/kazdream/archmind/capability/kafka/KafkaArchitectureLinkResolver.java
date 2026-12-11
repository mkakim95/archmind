package kz.kazdream.archmind.capability.kafka;

import java.util.ArrayList;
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
public final class KafkaArchitectureLinkResolver implements ArchitectureLinkResolver, ImpactRules {

    public static final String RESOURCE_KIND = "EVENT_CHANNEL";
    public static final String VERSION = "1.0.0";

    private static final String PRODUCES = "PRODUCES_EVENT";
    private static final String UNKNOWN_NAMESPACE_PREFIX = "unknown:";
    private static final String CONSUMES = "CONSUMES_EVENT";
    private static final String INTERACTION_EVIDENCE = "INTERACTION";
    private static final String NAMESPACE_EVIDENCE = "CLUSTER_NAMESPACE";
    private static final String TOPIC_NODE = "KAFKA_TOPIC";
    private static final String CODE_SYMBOL_NODE = "CODE_SYMBOL";
    private static final String CONFIGURATION_KIND = "CONFIGURATION_PROPERTY";

    /**
     * An event channel is confirmed from facts of the service being reconciled
     * only, so no other service's topics or configuration are read.
     */
    private static final RequiredLinkingFacts REQUIRED_FACTS = RequiredLinkingFacts.builder()
            .nodes(
                    LinkingFactRequirement.ownOnly(LinkingFactDetail.FULL),
                    TOPIC_NODE,
                    CODE_SYMBOL_NODE)
            .relations(
                    LinkingFactRequirement.ownOnly(LinkingFactDetail.FULL), PRODUCES, CONSUMES)
            .build();

    @Override
    public Set<NameMatchRule> nameMatchRules() {
        return Set.of(new NameMatchRule(RESOURCE_KIND, CONSUMES, UNKNOWN_NAMESPACE_PREFIX));
    }

    @Override
    public Set<String> directInteractions() {
        return Set.of(CONSUMES);
    }

    @Override
    public Set<Transfer> transfers() {
        return Set.of(new Transfer(PRODUCES, CONSUMES));
    }

    @Override
    public String name() {
        return "kafka";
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
        Map<String, List<LinkingEvidence>> namespaceEvidence = namespaceEvidence(context);
        Map<String, InteractionDraft> drafts = new LinkedHashMap<>();
        for (LinkingRelation relation : context.relations()) {
            if (!context.serviceId().equals(relation.serviceId())
                    || !(PRODUCES.equals(relation.type()) || CONSUMES.equals(relation.type()))) {
                continue;
            }
            LinkingNode topicNode = topicNode(relation, nodes);
            if (topicNode == null || !context.serviceId().equals(topicNode.serviceId())) {
                continue;
            }
            String topic = text(topicNode.attributes(), "topic");
            if (topic == null) {
                continue;
            }
            String clusterNamespace = text(topicNode.attributes(), "clusterNamespace");
            List<LinkingEvidence> clusterEvidence = clusterNamespace == null
                    ? List.of()
                    : namespaceEvidence.getOrDefault(clusterNamespace, List.of());
            boolean confirmed = clusterNamespace != null && !clusterEvidence.isEmpty();
            String namespaceKey = confirmed
                    ? clusterNamespace
                    : UNKNOWN_NAMESPACE_PREFIX + context.serviceId();
            CanonicalResource resource = CanonicalResource.create(
                    new ResourceKind(RESOURCE_KIND),
                    namespaceKey,
                    topic,
                    topic,
                    Map.of("topic", topic));
            String qualifier = CONSUMES.equals(relation.type())
                    ? "consumerGroup=" + valueOrEmpty(relation.attributes().get("consumerGroup"))
                    : "";
            String key = relation.type() + "|" + resource.id() + "|" + qualifier;
            InteractionDraft draft = drafts.computeIfAbsent(
                    key,
                    ignored -> new InteractionDraft(
                            resource,
                            relation.type(),
                            qualifier,
                            confirmed ? InteractionStatus.CONFIRMED : InteractionStatus.PROBABLE));
            draft.addSupport(InteractionSupport.Kind.NODE, topicNode.id(), "TOPIC");
            draft.addSupport(InteractionSupport.Kind.RELATION, relation.id(), "INTERACTION");
            draft.addEvidence(relation.evidence(), INTERACTION_EVIDENCE);
            if (confirmed) {
                draft.addEvidence(clusterEvidence, NAMESPACE_EVIDENCE);
            }
        }
        return drafts.values().stream()
                .map(this::interaction)
                .toList();
    }

    private InteractionCandidate interaction(InteractionDraft draft) {
        Set<String> roles = draft.status() == InteractionStatus.CONFIRMED
                ? Set.of(INTERACTION_EVIDENCE, NAMESPACE_EVIDENCE)
                : Set.of(INTERACTION_EVIDENCE);
        double confidence = draft.confidence(roles, 0.65, 0.79);
        return new InteractionCandidate(
                draft,
                confidence,
                roles,
                Map.of("direction", CONSUMES.equals(draft.interactionType())
                        ? "RESOURCE_TO_SERVICE"
                        : "SERVICE_TO_RESOURCE"));
    }

    private static Map<String, List<LinkingEvidence>> namespaceEvidence(LinkingContext context) {
        Map<String, Map<UUID, LinkingEvidence>> grouped = new LinkedHashMap<>();
        for (LinkingNode node : context.nodes()) {
            if (!context.serviceId().equals(node.serviceId())
                    || !CODE_SYMBOL_NODE.equals(node.type())
                    || !CONFIGURATION_KIND.equals(text(node.attributes(), "kind"))
                    || !KafkaClusterNamespace.BOOTSTRAP_SERVERS_PROPERTY.equals(
                            text(node.attributes(), "key"))) {
                continue;
            }
            KafkaClusterNamespace.fromConfiguration(text(node.attributes(), "resolvedValue"))
                    .ifPresent(namespace -> {
                        Map<UUID, LinkingEvidence> evidence = grouped.computeIfAbsent(
                                namespace, ignored -> new LinkedHashMap<>());
                        node.evidence().forEach(item -> evidence.putIfAbsent(item.id(), item));
                    });
        }
        Map<String, List<LinkingEvidence>> result = new LinkedHashMap<>();
        grouped.forEach((namespace, evidence) ->
                result.put(namespace, List.copyOf(evidence.values())));
        return result;
    }

    private static LinkingNode topicNode(
            LinkingRelation relation, Map<UUID, LinkingNode> nodes) {
        LinkingNode target = nodes.get(relation.targetNodeId());
        if (target != null && TOPIC_NODE.equals(target.type())) {
            return target;
        }
        LinkingNode source = nodes.get(relation.sourceNodeId());
        return source != null && TOPIC_NODE.equals(source.type()) ? source : null;
    }

    private static String text(Map<String, Object> attributes, String key) {
        Object value = attributes.get(key);
        if (value == null || value.toString().isBlank()) {
            return null;
        }
        return value.toString().strip();
    }

    private static String valueOrEmpty(Object value) {
        return value == null ? "" : value.toString().strip();
    }
}
