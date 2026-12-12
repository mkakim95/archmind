package kz.kazdream.archmind.retrieval.application;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.linking.domain.PathAvailability;
import kz.kazdream.archmind.linking.domain.ProjectionAvailability;
import kz.kazdream.archmind.linking.domain.ProjectionReadResult;
import kz.kazdream.archmind.llm.EmbeddingProperties;
import kz.kazdream.archmind.llm.application.port.out.EmbeddingModelException;
import kz.kazdream.archmind.llm.application.port.out.EmbeddingModelPort;
import kz.kazdream.archmind.retrieval.application.port.in.HybridRetrievalUseCase;
import kz.kazdream.archmind.retrieval.application.port.out.ArchitecturePathQueryPort;
import kz.kazdream.archmind.retrieval.application.port.out.ProjectionFactQueryPort;
import kz.kazdream.archmind.retrieval.application.port.out.RetrievalQueryPort.RetrievalCandidate;
import kz.kazdream.archmind.retrieval.application.port.out.RetrievalQueryPort;
import kz.kazdream.archmind.retrieval.domain.HybridRetrievalResponse;
import kz.kazdream.archmind.retrieval.domain.PathRetrievalRequest;
import kz.kazdream.archmind.retrieval.domain.PathRetrievalResponse;
import kz.kazdream.archmind.retrieval.domain.RetrievalEvidence;
import kz.kazdream.archmind.retrieval.domain.RetrievalRequest;
import kz.kazdream.archmind.retrieval.domain.RetrievalResult;
import kz.kazdream.archmind.retrieval.domain.RetrievalResultType;
import kz.kazdream.archmind.retrieval.domain.RetrievedPath;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class HybridRetrievalService implements HybridRetrievalUseCase {

    private static final Logger LOGGER = LoggerFactory.getLogger(HybridRetrievalService.class);

    private final RetrievalSnapshot snapshot;
    private final RetrievalQueryPort queries;
    private final EmbeddingModelPort embeddingModel;
    private final EmbeddingProperties embeddingProperties;
    private final RetrievalIntentRegistry intents;
    private final ProjectionFactQueryPort projectionFacts;
    private final ArchitecturePathQueryPort paths;

    @Autowired
    public HybridRetrievalService(
            RetrievalQueryPort queries,
            EmbeddingModelPort embeddingModel,
            EmbeddingProperties embeddingProperties,
            RetrievalIntentRegistry intents,
            ProjectionFactQueryPort projectionFacts,
            ArchitecturePathQueryPort paths,
            RetrievalSnapshot snapshot) {
        this.snapshot = snapshot;
        this.queries = queries;
        this.embeddingModel = embeddingModel;
        this.embeddingProperties = embeddingProperties;
        this.intents = intents;
        this.projectionFacts = projectionFacts;
        this.paths = paths;
    }

    @Override
    public HybridRetrievalResponse retrieve(RetrievalRequest request) {
        RetrievalIntent intent = intents.recognize(request.query());
        if (intent.mode() == RetrievalIntent.Mode.DIRECT_FACT) {
            var direct = snapshot.read(() -> direct(request, intent));
            if (direct != null) {
                return direct;
            }
        }

        // Do not hold the database snapshot while asking the model for a query vector.
        float[] vector = embed(request);
        return snapshot.read(() -> {
            if (intent.mode() == RetrievalIntent.Mode.DIRECT_FACT) {
                // An unqualified inventory can fall back to general search. Recheck that
                // choice in the same snapshot as the results in case a contract appeared.
                var direct = direct(request, intent);
                if (direct != null) {
                    return direct;
                }
                return search(request, intents.recognize(request.query(), StructuredFactIntent.Kind.MESSAGE_OPERATION), vector);
            }
            return search(request, intent, vector);
        });
    }

    private HybridRetrievalResponse direct(RetrievalRequest request, RetrievalIntent intent) {
        if (intent.directFact().kind() == StructuredFactIntent.Kind.MESSAGE_OPERATION) {
            var requested = intent.directFact();
            String language = Locale.forLanguageTag(request.responseLocale()).getLanguage();
            var inventory = new StructuredFactIntent(requested.kind(), requested.identifier(),
                    language.equals("en") || language.equals("ru") ? language : requested.language(), requested.contractFormat());
            var facts = queries.findExactFacts(inventory, request.serviceIds(), request.limit());
            if (!facts.isEmpty() || inventory.contractFormat() != null || hasOtherDirections(inventory, request)) {
                return response(request, facts, true, List.of(), null, null);
            }
            // Unqualified message questions also apply to repositories with no contract declarations.
            intent = intents.recognize(request.query(), StructuredFactIntent.Kind.MESSAGE_OPERATION);
        }
        if (intent.mode() == RetrievalIntent.Mode.DIRECT_FACT) {
            StructuredFactIntent direct = intent.directFact();
            if (direct.kind() == StructuredFactIntent.Kind.API_CALLER
                    || direct.kind() == StructuredFactIntent.Kind.API_EXPOSURE) {
                ProjectionReadResult<List<RetrievalCandidate>> exact =
                        projectionFacts.findHttpFacts(
                                direct, request.serviceIds(), request.limit());
                return response(
                        request,
                        exact.value(),
                        true,
                        List.of(),
                        exact.availability(),
                        null);
            }
            List<RetrievalCandidate> exact = queries.findExactFacts(
                    direct, request.serviceIds(), request.limit());
            return response(request, exact, true, List.of(), null, null);
        }

        return null;
    }

    private float[] embed(RetrievalRequest request) {
        if (!embeddingProperties.enabled()) {
            return null;
        }
        try {
            return embeddingModel.embed(List.of(request.searchQuery())).getFirst();
        } catch (EmbeddingModelException exception) {
            LOGGER.warn("Semantic query embedding unavailable; continuing with database retrieval");
            return null;
        }
    }

    private HybridRetrievalResponse search(RetrievalRequest request, RetrievalIntent intent, float[] vector) {
        int candidateLimit = Math.min(100, Math.max(request.limit() * 3, 20));
        List<RetrievalCandidate> candidates = new ArrayList<>();
        candidates.addAll(queries.findRelations(request.searchQuery(), request.serviceIds(), candidateLimit));
        candidates.addAll(queries.findNodes(request.searchQuery(), request.serviceIds(), candidateLimit));
        candidates.addAll(queries.searchText(request.searchQuery(), request.serviceIds(), candidateLimit));
        if (vector != null) {
            candidates.addAll(queries.searchSemantic(vector, request.serviceIds(), candidateLimit));
        }
        if (intent.mode() == RetrievalIntent.Mode.FLOW_EXPLANATION) {
            Set<UUID> seedEvidenceIds = candidates.stream()
                    .sorted(Comparator.comparingDouble(RetrievalCandidate::rawScore).reversed()
                            .thenComparing(RetrievalCandidate::key))
                    .limit(10)
                    .flatMap(candidate -> candidate.evidence().stream())
                    .map(RetrievalEvidence::evidenceId)
                    .collect(java.util.stream.Collectors.toCollection(java.util.LinkedHashSet::new));
            PathRetrievalResponse pathResponse = paths.findPaths(new PathRetrievalRequest(
                    request.query(), intent.seedIdentifier(), request.serviceIds(), seedEvidenceIds));
            return response(
                    request,
                    candidates,
                    false,
                    pathResponse.paths(),
                    pathResponse.projectionAvailability(),
                    pathResponse.pathAvailability());
        }
        return response(request, candidates, false, List.of(), null, null);
    }

    private boolean hasOtherDirections(StructuredFactIntent inventory, RetrievalRequest request) {
        if (inventory.identifier().equals("ANY")) return false;
        var anyDirection = new StructuredFactIntent(inventory.kind(), "ANY", inventory.language(), inventory.contractFormat());
        return !queries.findExactFacts(anyDirection, request.serviceIds(), 1).isEmpty();
    }

    private HybridRetrievalResponse response(
            RetrievalRequest request,
            List<RetrievalCandidate> candidates,
            boolean direct,
            List<RetrievedPath> paths,
            ProjectionAvailability projectionAvailability,
            PathAvailability pathAvailability) {
        Map<String, Accumulator> combined = new LinkedHashMap<>();
        candidates.forEach(candidate -> combined
                .computeIfAbsent(candidate.key(), ignored -> new Accumulator(candidate))
                .add(candidate));
        List<Accumulator> ranked = combined.values().stream()
                .sorted(Comparator.comparingDouble(Accumulator::score).reversed()
                        .thenComparing(Accumulator::key))
                .toList();

        List<RetrievalResult> results = new ArrayList<>();
        int characters = 0;
        for (Accumulator candidate : ranked) {
            if (results.size() >= request.limit() || characters >= request.maxContextCharacters()) {
                break;
            }
            int remaining = request.maxContextCharacters() - characters;
            if (candidate.requiresCompleteEvidence && candidate.content().length() > remaining) {
                continue;
            }
            String content = truncate(candidate.content(), remaining);
            if (content.isEmpty()) {
                break;
            }
            results.add(candidate.toResult(content));
            characters += content.length();
        }
        return new HybridRetrievalResponse(
                request.query(),
                direct,
                characters,
                results,
                paths,
                projectionAvailability,
                pathAvailability);
    }

    private static String truncate(String content, int limit) {
        if (limit <= 0) {
            return "";
        }
        if (content.length() <= limit) {
            return content;
        }
        if (limit == 1) {
            return "…";
        }
        return content.substring(0, limit - 1) + "…";
    }

    private static final class Accumulator {
        private final String key;
        private final java.util.UUID serviceId;
        private final boolean requiresCompleteEvidence;
        private String title;
        private String content;
        private final kz.kazdream.archmind.retrieval.domain.RetrievedRelation relation;
        private final Map<String, RetrievalEvidence> evidence = new LinkedHashMap<>();
        private double structured;
        private double graph;
        private double text;
        private double semantic;

        private Accumulator(RetrievalCandidate first) {
            this.key = first.key();
            this.requiresCompleteEvidence = first.requiresCompleteEvidence();
            this.serviceId = first.serviceId();
            this.title = first.title();
            this.content = first.content();
            this.relation = first.relation();
        }

        private void add(RetrievalCandidate candidate) {
            if (candidate.content().length() > content.length()) {
                content = candidate.content();
                title = candidate.title();
            }
            candidate.evidence().forEach(item -> evidence.putIfAbsent(item.identity(), item));
            double score = Math.max(0, Math.min(1, candidate.rawScore()));
            switch (candidate.type()) {
                case STRUCTURED_FACT -> structured = Math.max(structured, score);
                case GRAPH_RELATION -> graph = Math.max(graph, score);
                case TEXT_MATCH -> text = Math.max(text, score);
                case SEMANTIC_MATCH -> semantic = Math.max(semantic, score);
                case HYBRID_MATCH -> throw new IllegalArgumentException("HYBRID_MATCH is a fused result type");
            }
        }

        private String key() {
            return key;
        }

        private double score() {
            if (structured > 0) {
                return structured;
            }
            if (graph > 0) {
                return Math.min(1, 0.85 * graph + 0.15 * Math.max(text, semantic));
            }
            if (text > 0 && semantic > 0) {
                return Math.min(1, 0.45 * text + 0.55 * semantic + 0.1);
            }
            return Math.max(0.45 * text, 0.55 * semantic);
        }

        private RetrievalResultType type() {
            if (structured > 0) {
                return RetrievalResultType.STRUCTURED_FACT;
            }
            if (graph > 0) {
                return RetrievalResultType.GRAPH_RELATION;
            }
            if (text > 0 && semantic > 0) {
                return RetrievalResultType.HYBRID_MATCH;
            }
            return text > 0 ? RetrievalResultType.TEXT_MATCH : RetrievalResultType.SEMANTIC_MATCH;
        }

        private String content() {
            return content;
        }

        private RetrievalResult toResult(String boundedContent) {
            return new RetrievalResult(
                    key,
                    serviceId,
                    type(),
                    score(),
                    title,
                    boundedContent,
                    List.copyOf(evidence.values()),
                    relation,
                    requiresCompleteEvidence);
        }
    }
}
