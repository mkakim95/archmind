package kz.kazdream.archmind.diagram.application;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.diagram.DiagramProperties;
import kz.kazdream.archmind.diagram.application.port.in.VerifiedDiagramUseCase;
import kz.kazdream.archmind.diagram.application.port.out.DiagramQueryPort;
import kz.kazdream.archmind.diagram.application.port.out.DiagramQueryPort.StoredDiagramEvidence;
import kz.kazdream.archmind.diagram.application.port.out.DiagramQueryPort.StoredDiagramNode;
import kz.kazdream.archmind.diagram.application.port.out.DiagramQueryPort.StoredDiagramRelation;
import kz.kazdream.archmind.diagram.application.port.out.ProjectionDiagramQueryPort;
import kz.kazdream.archmind.diagram.domain.DiagramEdge;
import kz.kazdream.archmind.diagram.domain.DiagramEvidence;
import kz.kazdream.archmind.diagram.domain.DiagramLink;
import kz.kazdream.archmind.diagram.domain.DiagramNode;
import kz.kazdream.archmind.diagram.domain.DiagramType;
import kz.kazdream.archmind.diagram.domain.VerifiedDiagram;
import kz.kazdream.archmind.linking.domain.ProjectionAvailability;
import kz.kazdream.archmind.linking.domain.ProjectionReadResult;
import kz.kazdream.archmind.source.application.port.in.SourceLinkPort;
import kz.kazdream.archmind.servicecatalog.application.port.in.CatalogLookup;
import org.springframework.stereotype.Service;

@Service
public class VerifiedDiagramService implements VerifiedDiagramUseCase {

    private static final Comparator<StoredDiagramRelation> RELATION_ORDER = Comparator
            .comparing(StoredDiagramRelation::type)
            .thenComparing(relation -> relation.source().id())
            .thenComparing(relation -> relation.target().id())
            .thenComparing(StoredDiagramRelation::id);

    private final DiagramQueryPort queries;
    private final ProjectionDiagramQueryPort projectionQueries;
    private final CatalogLookup catalog;
    private final SourceLinkPort sourceLinks;
    private final DiagramProperties properties;
    private final DeterministicMermaidSerializer serializer;

    public VerifiedDiagramService(
            DiagramQueryPort queries,
            ProjectionDiagramQueryPort projectionQueries,
            CatalogLookup catalog,
            SourceLinkPort sourceLinks,
            DiagramProperties properties,
            DeterministicMermaidSerializer serializer) {
        this.queries = queries;
        this.projectionQueries = projectionQueries;
        this.catalog = catalog;
        this.sourceLinks = sourceLinks;
        this.properties = properties;
        this.serializer = serializer;
    }

    @Override
    public Optional<VerifiedDiagram> generate(DiagramCommand command) {
        validateServices(command.serviceIds());
        DiagramType type = DiagramType.resolve(command.type(), command.question());
        Set<kz.kazdream.archmind.knowledge.domain.RelationType> legacyTypes =
                new LinkedHashSet<>(type.relationTypes());
        legacyTypes.remove(kz.kazdream.archmind.knowledge.domain.RelationType.CALLS_HTTP);
        if (type == DiagramType.REST) {
            legacyTypes.clear();
        }
        List<StoredDiagramRelation> candidates = new ArrayList<>();
        if (!legacyTypes.isEmpty()) {
            candidates.addAll(queries.findVerifiedRelations(
                            command.serviceIds(), legacyTypes, properties.minimumEvidenceConfidence())
                    .stream()
                    .filter(relation -> !"CALLS_HTTP".equals(relation.type()))
                    .toList());
        }
        Set<String> legacyEdgeIds = candidates.stream()
                .map(relation -> StableDiagramIds.edge(relation.id()))
                .collect(java.util.stream.Collectors.toSet());
        boolean selectionNeedsProjection = !legacyEdgeIds.containsAll(command.selectedEdgeIds());
        boolean readProjection = type == DiagramType.REST || selectionNeedsProjection;
        ProjectionAvailability projectionAvailability = null;
        if (readProjection) {
            Set<String> interactionTypes = type == DiagramType.COMBINED
                    ? Set.of()
                    : type.relationTypes().stream().map(Enum::name).collect(java.util.stream.Collectors.toSet());
            ProjectionReadResult<List<StoredDiagramRelation>> projected =
                    projectionQueries.findVerifiedInteractions(
                            command.serviceIds(),
                            interactionTypes,
                            properties.minimumEvidenceConfidence());
            projectionAvailability = projected.availability();
            if (projectionAvailability != ProjectionAvailability.READY) {
                return Optional.of(new VerifiedDiagram(
                        type,
                        serializer.serialize(List.of(), List.of()),
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(),
                        false,
                        projectionAvailability));
            }
            candidates.addAll(projected.value());
        }
        List<StoredDiagramRelation> verified = candidates
                .stream()
                .filter(relation -> isInScope(relation, command.serviceIds(), type))
                .map(this::retainVerifiedEvidence)
                .filter(relation -> !relation.evidence().isEmpty()
                        && !relation.source().evidence().isEmpty()
                        && !relation.target().evidence().isEmpty())
                .sorted(RELATION_ORDER)
                .toList();
        validateSelection(command, verified);

        List<StoredDiagramRelation> selected = verified.stream()
                .filter(relation -> selected(command, relation))
                .toList();
        if (selected.isEmpty()) {
            return Optional.empty();
        }

        Projection projection = limit(selected);
        if (projection.relations().isEmpty()) {
            return Optional.empty();
        }
        List<DiagramEdge> edges = edges(projection.relations());
        List<DiagramNode> nodes = nodes(projection.relations());
        List<DiagramLink> links = links(edges);
        List<DiagramEvidence> evidence = evidence(projection.relations());
        return Optional.of(new VerifiedDiagram(
                type,
                serializer.serialize(nodes, links),
                nodes,
                edges,
                links,
                evidence,
                projection.truncated(),
                projectionAvailability));
    }

    private void validateServices(Set<UUID> serviceIds) {
        for (UUID serviceId : serviceIds) {
            var service = catalog.findService(serviceId).orElseThrow(() -> new DiagramRequestException(
                    "UNKNOWN_SERVICE", "selected service is outside the catalog: " + serviceId));
            if (!service.active()) {
                throw new DiagramRequestException(
                        "INACTIVE_SERVICE", "selected service is inactive: " + serviceId);
            }
        }
    }

    private boolean isInScope(
            StoredDiagramRelation relation, Set<UUID> serviceIds, DiagramType type) {
        return relation != null
                && relation.id() != null
                && relation.serviceId() != null
                && relation.type() != null
                && relation.source() != null
                && relation.target() != null
                && serviceIds.contains(relation.serviceId())
                && nodeInScope(relation.source(), serviceIds)
                && nodeInScope(relation.target(), serviceIds)
                && (type == DiagramType.COMBINED
                        || type.relationTypes().stream()
                                .map(Enum::name)
                                .anyMatch(relation.type()::equals));
    }

    private static boolean nodeInScope(StoredDiagramNode node, Set<UUID> serviceIds) {
        return node.serviceId() == null || serviceIds.contains(node.serviceId());
    }

    private StoredDiagramRelation retainVerifiedEvidence(StoredDiagramRelation relation) {
        return new StoredDiagramRelation(
                relation.id(),
                relation.serviceId(),
                relation.type(),
                retainVerifiedEvidence(relation.source()),
                retainVerifiedEvidence(relation.target()),
                retainVerifiedEvidence(relation.evidence()));
    }

    private StoredDiagramNode retainVerifiedEvidence(StoredDiagramNode node) {
        return new StoredDiagramNode(
                node.id(), node.serviceId(), node.type(), node.label(), node.attributes(),
                node.participatingServiceIds(),
                retainVerifiedEvidence(node.evidence()));
    }

    private List<StoredDiagramEvidence> retainVerifiedEvidence(
            List<StoredDiagramEvidence> evidence) {
        Map<UUID, StoredDiagramEvidence> distinct = new LinkedHashMap<>();
        evidence.stream()
                .filter(item -> item != null
                        && item.id() != null
                        && item.confidence() >= properties.minimumEvidenceConfidence()
                        && item.confidence() <= 1)
                .sorted(Comparator.comparingDouble(StoredDiagramEvidence::confidence).reversed()
                        .thenComparing(StoredDiagramEvidence::filePath)
                        .thenComparingInt(StoredDiagramEvidence::startLine)
                        .thenComparing(StoredDiagramEvidence::id))
                .forEach(item -> distinct.putIfAbsent(item.id(), item));
        return List.copyOf(distinct.values());
    }

    private static void validateSelection(
            DiagramCommand command, List<StoredDiagramRelation> relations) {
        Set<String> nodeIds = new LinkedHashSet<>();
        Set<String> edgeIds = new LinkedHashSet<>();
        for (StoredDiagramRelation relation : relations) {
            nodeIds.add(StableDiagramIds.node(relation.source().id()));
            nodeIds.add(StableDiagramIds.node(relation.target().id()));
            edgeIds.add(StableDiagramIds.edge(relation.id()));
        }
        Set<String> unknownNodes = difference(command.selectedNodeIds(), nodeIds);
        Set<String> unknownEdges = difference(command.selectedEdgeIds(), edgeIds);
        if (!unknownNodes.isEmpty() || !unknownEdges.isEmpty()) {
            throw new DiagramRequestException(
                    "INVALID_DIAGRAM_SELECTION",
                    "diagram selection contains identifiers outside the verified projection");
        }
        if (!command.selectedNodeIds().isEmpty()) {
            for (StoredDiagramRelation relation : relations) {
                if (!command.selectedEdgeIds().contains(StableDiagramIds.edge(relation.id()))) {
                    continue;
                }
                if (!command.selectedNodeIds().contains(StableDiagramIds.node(relation.source().id()))
                        || !command.selectedNodeIds().contains(StableDiagramIds.node(relation.target().id()))) {
                    throw new DiagramRequestException(
                            "INVALID_DIAGRAM_SELECTION",
                            "selected diagram edge references a node outside the node selection");
                }
            }
        }
    }

    private static Set<String> difference(Set<String> requested, Set<String> available) {
        Set<String> unknown = new LinkedHashSet<>(requested);
        unknown.removeAll(available);
        return unknown;
    }

    private static boolean selected(DiagramCommand command, StoredDiagramRelation relation) {
        if (!command.selectedEdgeIds().isEmpty()
                && !command.selectedEdgeIds().contains(StableDiagramIds.edge(relation.id()))) {
            return false;
        }
        return command.selectedNodeIds().isEmpty()
                || (command.selectedNodeIds().contains(StableDiagramIds.node(relation.source().id()))
                        && command.selectedNodeIds().contains(StableDiagramIds.node(relation.target().id())));
    }

    private Projection limit(List<StoredDiagramRelation> selected) {
        Set<UUID> nodeIds = new LinkedHashSet<>();
        List<StoredDiagramRelation> accepted = new ArrayList<>();
        boolean truncated = false;
        for (StoredDiagramRelation relation : selected) {
            Set<UUID> prospective = new LinkedHashSet<>(nodeIds);
            prospective.add(relation.source().id());
            prospective.add(relation.target().id());
            if (accepted.size() >= properties.maxEdges() || prospective.size() > properties.maxNodes()) {
                truncated = true;
                continue;
            }
            nodeIds.addAll(prospective);
            accepted.add(relation);
        }
        return new Projection(List.copyOf(accepted), truncated);
    }

    private static List<DiagramEdge> edges(List<StoredDiagramRelation> relations) {
        return relations.stream()
                .map(relation -> new DiagramEdge(
                        StableDiagramIds.edge(relation.id()),
                        relation.serviceId(),
                        StableDiagramIds.node(relation.source().id()),
                        StableDiagramIds.node(relation.target().id()),
                        relation.type(),
                        relation.evidence().stream().map(StoredDiagramEvidence::id).toList()))
                .sorted(Comparator.comparing(DiagramEdge::id))
                .toList();
    }

    /**
     * The arrows to draw. Every relation between the same two nodes in the same direction shares
     * one arrow: a service that reads and writes the same table is one connection carrying two
     * facts. The arrow is named after the first of its edges, so it is as stable as they are.
     */
    private static List<DiagramLink> links(List<DiagramEdge> edges) {
        Map<String, List<DiagramEdge>> grouped = new LinkedHashMap<>();
        for (DiagramEdge edge : edges) {
            grouped.computeIfAbsent(
                            edge.sourceNodeId() + ' ' + edge.targetNodeId(),
                            ignored -> new ArrayList<>())
                    .add(edge);
        }
        return grouped.values().stream()
                .map(group -> new DiagramLink(
                        StableDiagramIds.link(group.getFirst().id()),
                        group.getFirst().sourceNodeId(),
                        group.getFirst().targetNodeId(),
                        group.stream().map(DiagramEdge::id).toList(),
                        group.stream().map(DiagramEdge::type).distinct().toList()))
                .sorted(Comparator.comparing(DiagramLink::id))
                .toList();
    }

    private static List<DiagramNode> nodes(List<StoredDiagramRelation> relations) {
        Map<UUID, NodeMaterial> material = new LinkedHashMap<>();
        for (StoredDiagramRelation relation : relations) {
            mergeNode(material, relation.source());
            mergeNode(material, relation.target());
        }
        return material.values().stream()
                .map(item -> new DiagramNode(
                        StableDiagramIds.node(item.node().id()),
                        item.node().serviceId(),
                        item.node().type(),
                        item.node().label(),
                        item.node().attributes(),
                        item.node().participatingServiceIds(),
                        item.evidenceIds().stream().sorted().toList()))
                .sorted(Comparator.comparing(DiagramNode::id))
                .toList();
    }

    private static void mergeNode(
            Map<UUID, NodeMaterial> material,
            StoredDiagramNode node) {
        NodeMaterial current = material.computeIfAbsent(
                node.id(), ignored -> new NodeMaterial(node, new LinkedHashSet<>()));
        node.evidence().stream().map(StoredDiagramEvidence::id).forEach(current.evidenceIds()::add);
    }

    private List<DiagramEvidence> evidence(List<StoredDiagramRelation> relations) {
        Map<UUID, StoredDiagramEvidence> distinct = new LinkedHashMap<>();
        relations.stream()
                .flatMap(relation -> java.util.stream.Stream.of(
                                relation.evidence().stream(),
                                relation.source().evidence().stream(),
                                relation.target().evidence().stream())
                        .flatMap(stream -> stream))
                .sorted(Comparator.comparing(StoredDiagramEvidence::id))
                .forEach(item -> distinct.putIfAbsent(item.id(), item));
        return distinct.values().stream().map(item -> new DiagramEvidence(
                item.id(),
                item.repositoryId(),
                item.repository(),
                item.filePath(),
                item.startLine(),
                item.endLine(),
                item.commitSha(),
                item.analyzer(),
                item.confidence(),
                sourceLinks.create(
                        item.provider(), item.repositoryUrl(), item.commitSha(), item.filePath(),
                        item.startLine(), item.endLine())))
                .toList();
    }

    private record Projection(List<StoredDiagramRelation> relations, boolean truncated) {}

    private record NodeMaterial(StoredDiagramNode node, Set<UUID> evidenceIds) {}
}
