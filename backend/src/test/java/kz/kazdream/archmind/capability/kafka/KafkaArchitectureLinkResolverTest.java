package kz.kazdream.archmind.capability.kafka;

import static kz.kazdream.archmind.capability.TestLinkingFacts.context;
import static kz.kazdream.archmind.capability.TestLinkingFacts.declared;
import static kz.kazdream.archmind.capability.TestLinkingFacts.evidence;
import static kz.kazdream.archmind.capability.TestLinkingFacts.id;
import static kz.kazdream.archmind.capability.TestLinkingFacts.node;
import static kz.kazdream.archmind.capability.TestLinkingFacts.relation;
import static kz.kazdream.archmind.capability.TestLinkingFacts.resolvedInteractions;
import static kz.kazdream.archmind.capability.TestLinkingFacts.service;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import kz.kazdream.archmind.linking.domain.InteractionStatus;
import kz.kazdream.archmind.linking.domain.LinkingContext;
import kz.kazdream.archmind.linking.domain.LinkingEvidence;
import kz.kazdream.archmind.linking.domain.LinkingNode;
import kz.kazdream.archmind.linking.domain.LinkingRelation;
import kz.kazdream.archmind.linking.domain.ResolvedInteraction;
import org.junit.jupiter.api.Test;

class KafkaArchitectureLinkResolverTest {

    private final KafkaArchitectureLinkResolver resolver = new KafkaArchitectureLinkResolver();

    @Test
    void usesGenericFactsAndPhysicalNamespaceRatherThanServiceIdentity() {
        UUID firstService = id("arbitrary-service-one");
        UUID secondService = id("arbitrary-service-two");

        ResolvedInteraction first = resolve(firstService, "Any name", "broker:19092", "asset.events");
        ResolvedInteraction second = resolve(secondService, "Renamed completely", "BROKER:19092", "asset.events");

        assertThat(first.status()).isEqualTo(InteractionStatus.CONFIRMED);
        assertThat(second.status()).isEqualTo(InteractionStatus.CONFIRMED);
        assertThat(first.confidence()).isEqualTo(1.0);
        assertThat(second.confidence()).isEqualTo(1.0);
        assertThat(first.resource().id()).isEqualTo(second.resource().id());
        assertThat(first.interactionType()).isEqualTo(second.interactionType());
        assertThat(first.id()).isNotEqualTo(second.id());
    }

    @Test
    void doesNotJoinEqualTopicNamesAcrossDifferentClusters() {
        ResolvedInteraction first = resolve(id("first"), "First", "one:9092", "shared.events");
        ResolvedInteraction second = resolve(id("second"), "Second", "two:9092", "shared.events");

        assertThat(first.resource().id()).isNotEqualTo(second.resource().id());
    }

    @Test
    void keepsAnUnknownClusterOutOfConfirmedPaths() {
        UUID serviceId = id("unknown-cluster");
        LinkingEvidence interactionEvidence = evidence(serviceId, "producer");
        LinkingNode topic = node(
                serviceId,
                "topic",
                "KAFKA_TOPIC",
                Map.of("topic", "shared.events"),
                interactionEvidence);
        LinkingRelation relation = relation(
                serviceId,
                "produces",
                id("producer-symbol"),
                topic.id(),
                "PRODUCES_EVENT",
                Map.of(),
                interactionEvidence);

        LinkingContext linkingContext = context(
                        serviceId,
                        List.of(service(serviceId, "Unknown", "unknown")),
                        List.of(topic),
                        List.of(relation));
        ResolvedInteraction result = resolvedInteractions(resolver, linkingContext)
                .getFirst();

        assertThat(result.status()).isEqualTo(InteractionStatus.PROBABLE);
        assertThat(result.confidence()).isEqualTo(0.65);
    }

    @Test
    void resolvesTheSameInteractionsFromOnlyTheFactTypesItDeclared() {
        UUID serviceId = id("declaration");
        LinkingContext stored = withUndeclaredFacts(serviceId);
        LinkingContext declaredOnly = declared(stored, resolver.requiredFacts());

        assertThat(declaredOnly.nodes()).hasSizeLessThan(stored.nodes().size());
        assertThat(declaredOnly.relations()).hasSizeLessThan(stored.relations().size());
        assertThat(resolvedInteractions(resolver, stored)).isNotEmpty();
        assertThat(resolvedInteractions(resolver, declaredOnly))
                .containsExactlyElementsOf(resolvedInteractions(resolver, stored));
    }

    /** Adds a neighbouring service and fact types other capabilities declare. */
    private static LinkingContext withUndeclaredFacts(UUID serviceId) {
        LinkingContext own = producerContext(serviceId, "Arbitrary", "broker:19092", "asset.events");
        UUID neighbourId = id("neighbour:" + serviceId);
        LinkingContext neighbour =
                producerContext(neighbourId, "Neighbour", "broker:19092", "asset.events");
        List<LinkingNode> nodes = new ArrayList<>(own.nodes());
        nodes.addAll(neighbour.nodes());
        nodes.add(node(
                serviceId,
                "table",
                "DATABASE_TABLE",
                Map.of("table", "asset_record"),
                evidence(serviceId, "table")));
        List<LinkingRelation> relations = new ArrayList<>(own.relations());
        relations.addAll(neighbour.relations());
        return context(
                serviceId,
                List.of(
                        service(serviceId, "Arbitrary", "arbitrary"),
                        service(neighbourId, "Neighbour", "neighbour")),
                nodes,
                relations);
    }

    private ResolvedInteraction resolve(
            UUID serviceId, String serviceName, String brokers, String topicName) {
        LinkingContext linkingContext = producerContext(serviceId, serviceName, brokers, topicName);
        return resolvedInteractions(resolver, linkingContext).getFirst();
    }

    private static LinkingContext producerContext(
            UUID serviceId, String serviceName, String brokers, String topicName) {
        String namespace = KafkaClusterNamespace.fromConfiguration(brokers).orElseThrow();
        LinkingEvidence configurationEvidence = evidence(serviceId, "configuration");
        LinkingEvidence producerEvidence = evidence(serviceId, "producer");
        List<LinkingNode> nodes = new ArrayList<>();
        nodes.add(node(
                serviceId,
                "configuration",
                "CODE_SYMBOL",
                Map.of(
                        "kind", "CONFIGURATION_PROPERTY",
                        "key", KafkaClusterNamespace.BOOTSTRAP_SERVERS_PROPERTY,
                        "resolvedValue", brokers),
                configurationEvidence));
        LinkingNode topic = node(
                serviceId,
                "topic",
                "KAFKA_TOPIC",
                Map.of("topic", topicName, "clusterNamespace", namespace),
                producerEvidence);
        nodes.add(topic);
        LinkingRelation relation = relation(
                serviceId,
                "produces",
                id("producer-symbol:" + serviceId),
                topic.id(),
                "PRODUCES_EVENT",
                Map.of(),
                producerEvidence);
        return context(
                serviceId,
                List.of(service(serviceId, serviceName, serviceName, "arbitrary-alias")),
                nodes,
                List.of(relation));
    }
}
