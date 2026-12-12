package kz.kazdream.archmind.capability.http;

import static kz.kazdream.archmind.capability.TestLinkingFacts.evidence;
import static kz.kazdream.archmind.capability.TestLinkingFacts.id;
import static kz.kazdream.archmind.capability.TestLinkingFacts.node;
import static kz.kazdream.archmind.capability.TestLinkingFacts.relation;
import static kz.kazdream.archmind.capability.TestLinkingFacts.resolvedInteractions;
import static kz.kazdream.archmind.capability.TestLinkingFacts.service;
import static kz.kazdream.archmind.capability.TestLinkingFacts.store;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.capability.TestLinkingFactStore;
import kz.kazdream.archmind.linking.application.port.out.LinkingFactAccess;
import kz.kazdream.archmind.linking.domain.InteractionStatus;
import kz.kazdream.archmind.linking.domain.InteractionSupport;
import kz.kazdream.archmind.linking.domain.LinkingEvidence;
import kz.kazdream.archmind.linking.domain.LinkingNode;
import kz.kazdream.archmind.linking.domain.LinkingRelation;
import kz.kazdream.archmind.linking.domain.LinkingService;
import kz.kazdream.archmind.linking.domain.ResolvedInteraction;
import org.junit.jupiter.api.Test;

class HttpArchitectureLinkResolverTest {

    private static final UUID CALLER_ID = id("caller-service");
    private static final UUID TARGET_ID = id("target-service");
    private static final UUID UNRELATED_ID = id("unrelated-service");

    private final HttpArchitectureLinkResolver resolver = new HttpArchitectureLinkResolver();

    @Test
    void resolvesTheSameCallerEndpointPairInAnyFactOrder() {
        HttpFacts facts = facts(false);
        ResolvedInteraction ordered = callerInteraction(facts.withOrder(false));
        ResolvedInteraction reversed = callerInteraction(facts.withOrder(true));

        assertThat(ordered.status()).isEqualTo(InteractionStatus.CONFIRMED);
        assertThat(ordered.confidence()).isEqualTo(1.0);
        assertThat(reversed).isEqualTo(ordered);
        assertThat(ordered.resource().id())
                .isEqualTo(exposureInteraction(facts.withOrder(false)).resource().id());
    }

    @Test
    void refusesToConfirmAnAmbiguousEndpointMatch() {
        ResolvedInteraction result = callerInteraction(facts(true).withOrder(false));

        assertThat(result.status()).isEqualTo(InteractionStatus.UNRESOLVED);
        assertThat(result.confidence()).isEqualTo(0.6);
    }

    @Test
    void resolvesTheSameInteractionsFromOnlyTheFactTypesItDeclared() {
        HttpFacts facts = facts(false);
        TestLinkingFactStore narrow = facts.withOrder(false);
        TestLinkingFactStore wide = facts.withUndeclaredFacts();

        LinkingFactAccess access = wide.access(CALLER_ID, resolver.requiredFacts());
        assertThat(access.context().nodes())
                .extracting(LinkingNode::serviceId, LinkingNode::type)
                .containsOnly(tuple(CALLER_ID, "CODE_SYMBOL"));
        assertThat(access.context().facts().nodeIndex()).isEmpty();
        assertThat(resolvedInteractions(resolver, access))
                .isNotEmpty()
                .containsExactlyElementsOf(resolvedInteractions(
                        resolver, narrow.access(CALLER_ID, resolver.requiredFacts())));
    }

    @Test
    void readsOnlyThePeersItReferencedAndOnlyTheEndpointsItMatched() {
        HttpFacts facts = facts(false);
        TestLinkingFactStore store = facts.withUndeclaredFacts();

        LinkingFactAccess access = store.access(CALLER_ID, resolver.requiredFacts());
        resolvedInteractions(resolver, access);

        assertThat(store.peerRequests())
                .as("the installation-wide slice must never be read")
                .containsExactly(Set.of(TARGET_ID));
        assertThat(store.hydrationRequests()).hasSize(1);
        assertThat(store.hydrationRequests().getFirst())
                .containsExactlyInAnyOrder(facts.endpointId(), facts.exposureId());
        assertThat(store.hydrationRequests().getFirst())
                .doesNotContain(facts.secondEndpointId(), facts.unrelatedEndpointId());
    }

    @Test
    void asksForNoPeerFactsWithoutAnAddressedCallSite() {
        TestLinkingFactStore store = store(
                List.of(service(CALLER_ID, "Origin Alpha", "origin-alpha")),
                List.of(endpoint(CALLER_ID, "endpoint", "/v1/assets/{assetId}",
                        evidence(CALLER_ID, "http-endpoint"))),
                List.of());

        List<ResolvedInteraction> interactions = resolvedInteractions(
                resolver, store.access(CALLER_ID, resolver.requiredFacts()));

        assertThat(interactions)
                .extracting(ResolvedInteraction::interactionType)
                .containsExactly("EXPOSES_API");
        assertThat(store.peerRequests()).isEmpty();
        assertThat(store.hydrationRequests()).isEmpty();
    }

    @Test
    void leavesACallUnresolvedWhenTheMatchedEndpointLostItsSupport() {
        HttpFacts facts = facts(false);

        ResolvedInteraction result = callerInteraction(
                facts.withOrder(false).losingSupportOf(facts.endpointId()));

        assertThat(result.status()).isEqualTo(InteractionStatus.UNRESOLVED);
        assertThat(result.confidence()).isEqualTo(0.6);
        assertThat(result.support())
                .as("an unconfirmed call is supported by its own call site alone")
                .extracting(InteractionSupport::role)
                .containsOnly("CALL", "CALL_SITE");
    }

    @Test
    void leavesACallUnresolvedWhenTheMatchedEndpointStoppedBeingReadable() {
        HttpFacts facts = facts(false);
        TestLinkingFactStore store = facts.withOrder(false);

        ResolvedInteraction result = callerInteraction(store.losingAfterMatch(facts.endpointId()));

        assertThat(result.status()).isEqualTo(InteractionStatus.UNRESOLVED);
        assertThat(result.confidence()).isEqualTo(0.6);
    }

    @Test
    void neverConfirmsADirectHandlerWhenARouteCouldInterceptTheRequest() {
        var facts = facts(false);
        for (String path : List.of("/v1/assets/**", "/v2/**")) {
            var route = node(TARGET_ID, "route", "CODE_SYMBOL", Map.of("kind", "HTTP_ROUTE",
                    "predicates", List.of(Map.of("operation", "PATH", "argument", path, "line", 3))),
                    evidence(TARGET_ID, "gateway"));
            var result = callerInteraction(store(facts.services, List.of(facts.call, facts.endpoint, route),
                    List.of(facts.exposure)));
            assertThat(result.status()).isEqualTo(path.startsWith("/v1")
                    ? InteractionStatus.UNRESOLVED : InteractionStatus.CONFIRMED);
        }
    }

    private ResolvedInteraction callerInteraction(TestLinkingFactStore store) {
        return interaction(store, CALLER_ID, "CALLS_HTTP");
    }

    private ResolvedInteraction exposureInteraction(TestLinkingFactStore store) {
        return interaction(store, TARGET_ID, "EXPOSES_API");
    }

    private ResolvedInteraction interaction(
            TestLinkingFactStore store, UUID serviceId, String interactionType) {
        return resolvedInteractions(resolver, store.access(serviceId, resolver.requiredFacts()))
                .stream()
                .filter(interaction -> interaction.interactionType().equals(interactionType))
                .findFirst()
                .orElseThrow();
    }

    private static HttpFacts facts(boolean ambiguous) {
        return new HttpFacts(ambiguous);
    }

    private static LinkingNode endpoint(
            UUID serviceId, String name, String path, LinkingEvidence evidence) {
        return node(
                serviceId,
                name,
                "API_ENDPOINT",
                Map.of(
                        "httpMethod", "GET",
                        "path", path,
                        "pathResolved", true),
                evidence);
    }

    /** A caller naming one target, a target exposing the endpoint it names. */
    private static final class HttpFacts {

        private final boolean ambiguous;
        private final List<LinkingService> services = List.of(
                service(CALLER_ID, "Origin Alpha", "origin-alpha"),
                service(TARGET_ID, "Destination Omega", "destination-omega"),
                service(UNRELATED_ID, "Unrelated Sigma", "unrelated-sigma"));
        private final LinkingNode call;
        private final LinkingNode endpoint;
        private final LinkingNode secondEndpoint;
        private final LinkingNode unrelatedEndpoint;
        private final LinkingRelation exposure;

        private HttpFacts(boolean ambiguous) {
            this.ambiguous = ambiguous;
            LinkingEvidence callEvidence = evidence(CALLER_ID, "http-call");
            LinkingEvidence endpointEvidence = evidence(TARGET_ID, "http-endpoint");
            this.call = node(
                    CALLER_ID,
                    "call",
                    "CODE_SYMBOL",
                    Map.of(
                            "kind", "HTTP_CLIENT_CALL",
                            "targetIdentity", "DESTINATION-OMEGA.internal:8080",
                            "httpMethod", "GET",
                            "path", "/v1/assets/42"),
                    callEvidence);
            this.endpoint = endpoint(
                    TARGET_ID, "endpoint", "/v1/assets/{assetId}", endpointEvidence);
            this.secondEndpoint = endpoint(
                    TARGET_ID, "second-endpoint", "/v1/assets/{id}", endpointEvidence);
            this.unrelatedEndpoint = endpoint(
                    UNRELATED_ID,
                    "unrelated-endpoint",
                    "/v1/assets/{assetId}",
                    evidence(UNRELATED_ID, "http-endpoint"));
            this.exposure = relation(
                    TARGET_ID,
                    "exposure",
                    id("handler:" + TARGET_ID),
                    endpoint.id(),
                    "EXPOSES_API",
                    Map.of(),
                    endpointEvidence);
        }

        private UUID endpointId() {
            return endpoint.id();
        }

        private UUID secondEndpointId() {
            return secondEndpoint.id();
        }

        private UUID exposureId() {
            return exposure.id();
        }

        private UUID unrelatedEndpointId() {
            return unrelatedEndpoint.id();
        }

        private TestLinkingFactStore withOrder(boolean reversed) {
            List<LinkingNode> nodes = new ArrayList<>(List.of(call, endpoint));
            if (ambiguous) {
                nodes.add(secondEndpoint);
            }
            nodes.add(unrelatedEndpoint);
            List<LinkingRelation> relations = new ArrayList<>(List.of(exposure));
            if (reversed) {
                Collections.reverse(nodes);
                Collections.reverse(relations);
            }
            return store(services, nodes, relations);
        }

        /** Adds fact types other capabilities declare, which this resolver must ignore. */
        private TestLinkingFactStore withUndeclaredFacts() {
            List<LinkingNode> nodes = new ArrayList<>(List.of(call, endpoint));
            if (ambiguous) {
                nodes.add(secondEndpoint);
            }
            nodes.add(unrelatedEndpoint);
            nodes.add(node(
                    CALLER_ID,
                    "topic",
                    "KAFKA_TOPIC",
                    Map.of("topic", "arbitrary.events"),
                    evidence(CALLER_ID, "topic")));
            nodes.add(node(
                    TARGET_ID,
                    "foreign-call",
                    "CODE_SYMBOL",
                    Map.of(
                            "kind", "HTTP_CLIENT_CALL",
                            "targetIdentity", "origin-alpha",
                            "httpMethod", "GET",
                            "path", "/v1/unrelated"),
                    evidence(TARGET_ID, "unrelated")));
            List<LinkingRelation> relations = new ArrayList<>(List.of(exposure));
            relations.add(relation(
                    CALLER_ID,
                    "write",
                    id("query-symbol:" + CALLER_ID),
                    id("table:" + CALLER_ID),
                    "WRITES_TABLE",
                    Map.of(),
                    evidence(CALLER_ID, "write")));
            return store(services, nodes, relations);
        }
    }
}
