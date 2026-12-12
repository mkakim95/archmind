package kz.kazdream.archmind.capability.http;

import static kz.kazdream.archmind.linking.domain.LinkingFactDetail.FULL;
import static kz.kazdream.archmind.linking.domain.LinkingFactDetail.IDENTITY;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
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
import kz.kazdream.archmind.linking.domain.LinkingFactRequirement;
import kz.kazdream.archmind.linking.domain.LinkingFacts;
import kz.kazdream.archmind.linking.domain.LinkingNode;
import kz.kazdream.archmind.linking.domain.LinkingNodeIdentity;
import kz.kazdream.archmind.linking.domain.LinkingRelation;
import kz.kazdream.archmind.linking.domain.LinkingRelationIdentity;
import kz.kazdream.archmind.linking.domain.LinkingService;
import kz.kazdream.archmind.linking.domain.RequiredLinkingFacts;
import kz.kazdream.archmind.linking.domain.ResourceKind;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public final class HttpArchitectureLinkResolver implements ArchitectureLinkResolver, ImpactRules {

    public static final String RESOURCE_KIND = "API_ENDPOINT";
    public static final String VERSION = "1.1.0";

    private static final Logger LOGGER =
            LoggerFactory.getLogger(HttpArchitectureLinkResolver.class);

    private static final String CALLS = "CALLS_HTTP";
    private static final String EXPOSES = "EXPOSES_API";
    private static final String CALL_SITE = "CALL_SITE";
    private static final String TARGET_ENDPOINT = "TARGET_ENDPOINT";
    private static final String ENDPOINT_NODE = "API_ENDPOINT";
    private static final String CODE_SYMBOL_NODE = "CODE_SYMBOL";
    private static final String CLIENT_CALL_KIND = "HTTP_CLIENT_CALL";

    /**
     * A call site resolves against another service's endpoint, so endpoints and
     * their exposures are needed from peers as well. Peers are needed only as an
     * index: matching consumes a method, a path and possible route predicates.
     * Sources are loaded afterwards for the endpoints that actually matched.
     */
    private static final RequiredLinkingFacts REQUIRED_FACTS = RequiredLinkingFacts.builder()
            .nodes(LinkingFactRequirement.of(FULL, IDENTITY), ENDPOINT_NODE)
            .nodes(LinkingFactRequirement.of(FULL, IDENTITY), CODE_SYMBOL_NODE)
            .relations(LinkingFactRequirement.of(FULL, IDENTITY), EXPOSES)
            .build();

    @Override
    public Set<String> directInteractions() {
        return Set.of(CALLS);
    }

    @Override
    public Set<Transfer> transfers() {
        return Set.of(new Transfer(CALLS, EXPOSES), new Transfer(EXPOSES, CALLS));
    }

    @Override
    public String name() {
        return "http";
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
        Map<String, InteractionDraft> drafts = new LinkedHashMap<>();
        addExposures(context, drafts);
        addCalls(context, hydrator, drafts);
        return drafts.values().stream()
                .map(this::interaction)
                .toList();
    }

    private void addExposures(LinkingContext context, Map<String, InteractionDraft> drafts) {
        Map<UUID, List<LinkingRelation>> exposures = exposures(context.relations());
        for (LinkingNode endpoint : context.nodes()) {
            if (!context.serviceId().equals(endpoint.serviceId())
                    || !isResolvedEndpoint(endpoint.type(), endpoint.attributes())) {
                continue;
            }
            CanonicalResource resource =
                    endpointResource(endpoint.serviceId(), endpoint.attributes());
            InteractionDraft draft = drafts.computeIfAbsent(
                    EXPOSES + "|" + resource.id(),
                    ignored -> new InteractionDraft(
                            resource, EXPOSES, "", InteractionStatus.CONFIRMED));
            draft.addSupport(InteractionSupport.Kind.NODE, endpoint.id(), "ENDPOINT");
            List<LinkingRelation> relations = exposures.getOrDefault(endpoint.id(), List.of());
            relations.forEach(relation -> draft.addSupport(
                    InteractionSupport.Kind.RELATION, relation.id(), "EXPOSURE"));
            draft.addEvidence(endpoint.evidence(), TARGET_ENDPOINT);
            relations.forEach(relation -> draft.addEvidence(
                    relation.evidence(), TARGET_ENDPOINT));
        }
    }

    /**
     * Resolves call sites in three passes: recognize the peers this service names,
     * match paths against those peers' endpoint index, then load the sources for
     * the endpoints that matched. Each pass narrows what the next one has to read.
     */
    private void addCalls(
            LinkingContext context,
            LinkingFactHydrator hydrator,
            Map<String, InteractionDraft> drafts) {
        List<CallSite> callSites = callSites(context);
        if (callSites.isEmpty()) {
            return;
        }
        ServiceIndex services = ServiceIndex.create(context.services());
        List<TargetedCall> targeted = new ArrayList<>(callSites.size());
        Set<UUID> peerServiceIds = new LinkedHashSet<>();
        for (CallSite call : callSites) {
            UUID targetServiceId = call.addressed()
                    ? services.singleMatch(context.serviceId(), call.targetIdentity())
                    : null;
            if (targetServiceId != null) {
                peerServiceIds.add(targetServiceId);
            }
            targeted.add(new TargetedCall(call, targetServiceId));
        }

        LinkingFacts peers = peerServiceIds.isEmpty()
                ? LinkingFacts.empty()
                : hydrator.peers(peerServiceIds);
        EndpointIndex endpoints = EndpointIndex.create(peers.nodeIdentities());
        Map<UUID, List<LinkingRelationIdentity>> peerExposures =
                exposureIdentities(peers.relationIdentities());
        List<MatchedCall> matched = new ArrayList<>(targeted.size());
        Set<UUID> endpointIds = new LinkedHashSet<>();
        Set<UUID> exposureIds = new LinkedHashSet<>();
        for (TargetedCall call : targeted) {
            LinkingNodeIdentity endpoint = call.targetServiceId() == null
                    ? null
                    : endpoints.singleMatch(
                            call.targetServiceId(), call.site().method(), call.site().path());
            matched.add(new MatchedCall(call.site(), call.targetServiceId(), endpoint));
            if (endpoint != null) {
                endpointIds.add(endpoint.id());
                peerExposures.getOrDefault(endpoint.id(), List.of())
                        .forEach(exposure -> exposureIds.add(exposure.id()));
            }
        }

        LinkingFacts hydrated = endpointIds.isEmpty()
                ? LinkingFacts.empty()
                : hydrator.hydrate(endpointIds, exposureIds);
        Map<UUID, LinkingNode> hydratedEndpoints = new LinkedHashMap<>();
        hydrated.nodes().forEach(node -> hydratedEndpoints.put(node.id(), node));
        Map<UUID, LinkingRelation> hydratedExposures = new LinkedHashMap<>();
        hydrated.relations().forEach(relation -> hydratedExposures.put(relation.id(), relation));
        for (MatchedCall call : matched) {
            addCall(context, call, peerExposures, hydratedEndpoints, hydratedExposures, drafts);
        }
    }

    private void addCall(
            LinkingContext context,
            MatchedCall call,
            Map<UUID, List<LinkingRelationIdentity>> peerExposures,
            Map<UUID, LinkingNode> hydratedEndpoints,
            Map<UUID, LinkingRelation> hydratedExposures,
            Map<String, InteractionDraft> drafts) {
        LinkingNode endpoint = call.endpoint() == null
                ? null
                : hydratedEndpoints.get(call.endpoint().id());
        boolean confirmed = endpoint != null && !endpoint.evidence().isEmpty();
        if (call.endpoint() != null && !confirmed) {
            LOGGER.warn(
                    "HTTP call site left unresolved because its matched endpoint lost support"
                            + " service={} callSite={} endpoint={}",
                    context.serviceId(),
                    call.site().node().id(),
                    call.endpoint().id());
        }
        CanonicalResource resource = confirmed
                ? endpointResource(call.targetServiceId(), endpoint.attributes())
                : unresolvedResource(context.serviceId(), call.site());
        InteractionDraft draft = drafts.computeIfAbsent(
                CALLS + "|" + resource.id(),
                ignored -> new InteractionDraft(
                        resource,
                        CALLS,
                        "",
                        confirmed ? InteractionStatus.CONFIRMED : InteractionStatus.UNRESOLVED));
        draft.addSupport(InteractionSupport.Kind.NODE, call.site().node().id(), "CALL");
        draft.addEvidence(call.site().node().evidence(), CALL_SITE);
        if (!confirmed) {
            return;
        }
        List<LinkingRelation> exposures = peerExposures
                .getOrDefault(call.endpoint().id(), List.of()).stream()
                .map(identity -> hydratedExposures.get(identity.id()))
                .filter(Objects::nonNull)
                .toList();
        draft.addSupport(InteractionSupport.Kind.NODE, endpoint.id(), "ENDPOINT");
        exposures.forEach(exposure -> draft.addSupport(
                InteractionSupport.Kind.RELATION, exposure.id(), "EXPOSURE"));
        draft.addEvidence(endpoint.evidence(), TARGET_ENDPOINT);
        exposures.forEach(exposure -> draft.addEvidence(exposure.evidence(), TARGET_ENDPOINT));
    }

    private static List<CallSite> callSites(LinkingContext context) {
        List<CallSite> callSites = new ArrayList<>();
        for (LinkingNode node : context.nodes()) {
            if (!context.serviceId().equals(node.serviceId())
                    || !CODE_SYMBOL_NODE.equals(node.type())
                    || !CLIENT_CALL_KIND.equals(text(node.attributes(), "kind"))) {
                continue;
            }
            callSites.add(new CallSite(
                    node,
                    upper(text(node.attributes(), "httpMethod")),
                    text(node.attributes(), "path"),
                    text(node.attributes(), "targetIdentity")));
        }
        return callSites;
    }

    private InteractionCandidate interaction(InteractionDraft draft) {
        Set<String> roles = draft.status() == InteractionStatus.CONFIRMED
                ? draft.interactionType().equals(CALLS)
                        ? Set.of(CALL_SITE, TARGET_ENDPOINT)
                        : Set.of(TARGET_ENDPOINT)
                : Set.of(CALL_SITE);
        double confidence = draft.confidence(roles, 0.6, 0.79);
        return new InteractionCandidate(
                draft,
                confidence,
                roles,
                Map.of("direction", draft.interactionType().equals(EXPOSES)
                        ? "RESOURCE_TO_SERVICE"
                        : "SERVICE_TO_RESOURCE"));
    }

    private static Map<UUID, List<LinkingRelation>> exposures(List<LinkingRelation> relations) {
        Map<UUID, List<LinkingRelation>> exposures = new LinkedHashMap<>();
        for (LinkingRelation relation : relations) {
            if (!EXPOSES.equals(relation.type())) {
                continue;
            }
            exposures.computeIfAbsent(relation.targetNodeId(), ignored -> new ArrayList<>())
                    .add(relation);
        }
        exposures.replaceAll((nodeId, owned) -> List.copyOf(owned));
        return exposures;
    }

    private static Map<UUID, List<LinkingRelationIdentity>> exposureIdentities(
            List<LinkingRelationIdentity> relations) {
        Map<UUID, List<LinkingRelationIdentity>> exposures = new LinkedHashMap<>();
        for (LinkingRelationIdentity relation : relations) {
            if (!EXPOSES.equals(relation.type())) {
                continue;
            }
            exposures.computeIfAbsent(relation.targetNodeId(), ignored -> new ArrayList<>())
                    .add(relation);
        }
        exposures.replaceAll((nodeId, owned) -> List.copyOf(owned));
        return exposures;
    }

    private static boolean isResolvedEndpoint(String type, Map<String, Object> attributes) {
        return ENDPOINT_NODE.equals(type)
                && bool(attributes, "pathResolved")
                && text(attributes, "httpMethod") != null
                && text(attributes, "path") != null;
    }

    private static CanonicalResource endpointResource(
            UUID targetServiceId, Map<String, Object> attributes) {
        String method = upper(text(attributes, "httpMethod"));
        String path = HttpTargetNormalization.path(text(attributes, "path"));
        String canonicalKey = method + " " + path;
        return CanonicalResource.create(
                new ResourceKind(RESOURCE_KIND),
                targetServiceId.toString(),
                canonicalKey,
                canonicalKey,
                endpointAttributes(method, path));
    }

    private static CanonicalResource unresolvedResource(UUID serviceId, CallSite call) {
        String identity = call.targetIdentity() == null
                ? call.node().id().toString()
                : HttpTargetNormalization.identity(call.targetIdentity());
        String method = call.method() == null ? "UNKNOWN" : call.method();
        String label = method + " " + HttpTargetNormalization.path(call.path());
        return CanonicalResource.create(
                new ResourceKind(RESOURCE_KIND),
                "unresolved:" + serviceId + ":" + identity,
                label,
                label,
                endpointAttributes(method, call.path()));
    }

    private static Map<String, Object> endpointAttributes(String method, String path) {
        Map<String, Object> attributes = new LinkedHashMap<>();
        attributes.put("httpMethod", method);
        attributes.put("path", HttpTargetNormalization.path(path));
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

    private static String upper(String value) {
        return value == null ? null : value.toUpperCase(Locale.ROOT);
    }

    private static List<String> pathSegments(String path) {
        return List.of(HttpTargetNormalization.path(path).substring(1).split("/", -1));
    }

    /** A client call site of the service being reconciled. */
    private record CallSite(
            LinkingNode node, String method, String path, String targetIdentity) {

        /** Whether the call names both a peer and an endpoint to look for. */
        private boolean addressed() {
            return method != null && path != null && targetIdentity != null;
        }
    }

    private record TargetedCall(CallSite site, UUID targetServiceId) {}

    private record MatchedCall(
            CallSite site, UUID targetServiceId, LinkingNodeIdentity endpoint) {}

    private record EndpointKey(UUID serviceId, String method, int segmentCount) {}

    private record IndexedEndpoint(LinkingNodeIdentity endpoint, List<String> segments) {

        private boolean matches(List<String> callSegments) {
            for (int index = 0; index < segments.size(); index++) {
                String declared = segments.get(index);
                if (!(declared.startsWith("{") && declared.endsWith("}"))
                        && !declared.equals(callSegments.get(index))) {
                    return false;
                }
            }
            return true;
        }
    }

    private record ServiceIndex(Map<String, List<LinkingService>> byAlias) {

        private static ServiceIndex create(List<LinkingService> services) {
            Map<String, List<LinkingService>> byAlias = new LinkedHashMap<>();
            for (LinkingService service : services) {
                Set<String> aliases = new LinkedHashSet<>();
                for (String alias : service.aliases()) {
                    String normalized = HttpTargetNormalization.compactIdentity(alias);
                    if (normalized != null && !normalized.isBlank()) {
                        aliases.add(normalized);
                    }
                }
                aliases.forEach(alias -> byAlias
                        .computeIfAbsent(alias, ignored -> new ArrayList<>())
                        .add(service));
            }
            return new ServiceIndex(Map.copyOf(byAlias));
        }

        /** The peer this identity names, or nothing when it is unknown or ambiguous. */
        private UUID singleMatch(UUID sourceServiceId, String targetIdentity) {
            String normalized = HttpTargetNormalization.compactIdentity(targetIdentity);
            if (normalized == null || normalized.isBlank()) {
                return null;
            }
            List<LinkingService> matching = byAlias.getOrDefault(normalized, List.of()).stream()
                    .filter(service -> !sourceServiceId.equals(service.id()))
                    .limit(2)
                    .toList();
            return matching.size() == 1 ? matching.getFirst().id() : null;
        }
    }

    private record EndpointIndex(Map<EndpointKey, List<IndexedEndpoint>> byKey,
                                 Map<UUID, List<LinkingNodeIdentity>> routes) {

        private static EndpointIndex create(List<LinkingNodeIdentity> endpoints) {
            Map<EndpointKey, List<IndexedEndpoint>> byKey = new LinkedHashMap<>();
            Map<UUID, List<LinkingNodeIdentity>> routes = new LinkedHashMap<>();
            for (LinkingNodeIdentity endpoint : endpoints) {
                if (CODE_SYMBOL_NODE.equals(endpoint.type()) && "HTTP_ROUTE".equals(endpoint.attributes().get("kind"))) {
                    routes.computeIfAbsent(endpoint.serviceId(), ignored -> new ArrayList<>()).add(endpoint);
                    continue;
                }
                if (!isResolvedEndpoint(endpoint.type(), endpoint.attributes())) {
                    continue;
                }
                String method = upper(text(endpoint.attributes(), "httpMethod"));
                List<String> segments = pathSegments(text(endpoint.attributes(), "path"));
                EndpointKey key = new EndpointKey(endpoint.serviceId(), method, segments.size());
                byKey.computeIfAbsent(key, ignored -> new ArrayList<>())
                        .add(new IndexedEndpoint(endpoint, segments));
            }
            return new EndpointIndex(Map.copyOf(byKey), Map.copyOf(routes));
        }

        /** The endpoint this call matches, or nothing when the match is ambiguous. */
        private LinkingNodeIdentity singleMatch(
                UUID targetServiceId, String method, String callPath) {
            if (method == null || callPath == null) {
                return null;
            }
            List<String> callSegments = pathSegments(callPath);
            EndpointKey key = new EndpointKey(targetServiceId, method, callSegments.size());
            List<LinkingNodeIdentity> matching = byKey.getOrDefault(key, List.of()).stream()
                    .filter(endpoint -> endpoint.matches(callSegments))
                    .map(IndexedEndpoint::endpoint)
                    .limit(2)
                    .toList();
            if (matching.size() != 1) return null;
            // A gateway may also expose a local handler. Only the selected environment can
            // disambiguate interception, and any forwarding must remain a separate hop.
            for (var route : routes.getOrDefault(targetServiceId, List.of())) {
                if (HttpRouteResolver.couldIntercept(method, callPath, route.attributes())) return null;
            }
            return matching.getFirst();
        }
    }
}
