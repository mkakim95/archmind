package kz.kazdream.archmind.chat.application;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import kz.kazdream.archmind.chat.ChatProperties;
import kz.kazdream.archmind.chat.application.GroundedAnswerComposer.AnswerMaterial;
import kz.kazdream.archmind.chat.application.GroundingContextAssembler.GroundingContext;
import kz.kazdream.archmind.chat.application.port.in.GroundedChatUseCase;
import kz.kazdream.archmind.chat.application.port.out.ChatHistoryStore.Citation;
import kz.kazdream.archmind.chat.application.port.out.ChatHistoryStore;
import kz.kazdream.archmind.chat.application.port.out.ChatPublicationLookup;
import kz.kazdream.archmind.chat.application.port.out.RefusalContextLookup;
import kz.kazdream.archmind.chat.application.port.out.RefusalContextLookup.Candidate;
import kz.kazdream.archmind.chat.domain.RefusalDiagnostics;
import kz.kazdream.archmind.chat.domain.RefusalDiagnostics.Kind;
import kz.kazdream.archmind.chat.domain.RefusalDiagnostics.Observation;
import kz.kazdream.archmind.chat.domain.RefusalDiagnostics.Reason;
import kz.kazdream.archmind.chat.domain.ChatAnswer;
import kz.kazdream.archmind.chat.domain.ChatAnswerDetails;
import kz.kazdream.archmind.chat.domain.ChatAnswerStatus;
import kz.kazdream.archmind.chat.domain.ChatEvidence;
import kz.kazdream.archmind.chat.domain.ChatResponseMode;
import kz.kazdream.archmind.chat.domain.ChatSessionHistory;
import kz.kazdream.archmind.chat.domain.ChatSessionSummary;
import kz.kazdream.archmind.chat.domain.CitedPassage;
import kz.kazdream.archmind.diagram.application.DiagramCommand;
import kz.kazdream.archmind.diagram.application.DiagramRequestException;
import kz.kazdream.archmind.diagram.application.port.in.VerifiedDiagramUseCase;
import kz.kazdream.archmind.diagram.domain.DiagramType;
import kz.kazdream.archmind.diagram.domain.VerifiedDiagram;
import kz.kazdream.archmind.linking.domain.PathAvailability;
import kz.kazdream.archmind.linking.domain.ProjectionAvailability;
import kz.kazdream.archmind.retrieval.application.port.in.HybridRetrievalUseCase;
import kz.kazdream.archmind.retrieval.domain.HybridRetrievalResponse;
import kz.kazdream.archmind.retrieval.domain.RetrievalEvidence;
import kz.kazdream.archmind.retrieval.domain.RetrievalRequest;
import kz.kazdream.archmind.retrieval.domain.RetrievalResult;
import kz.kazdream.archmind.retrieval.domain.RetrievedRelation;
import kz.kazdream.archmind.servicecatalog.application.port.in.CatalogLookup;
import kz.kazdream.archmind.source.application.port.in.SourceLinkPort;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class GroundedChatService implements GroundedChatUseCase {

    public static final String INSUFFICIENT_DATA = GroundedAnswerComposer.INSUFFICIENT_DATA;

    private static final int OBSERVATION_LIMIT = 8;
    private final RefusalContextLookup refusalContext;
    private final HybridRetrievalUseCase retrieval;
    private final CatalogLookup catalog;
    private final ChatHistoryStore history;
    private final VerifiedDiagramUseCase diagrams;
    private final SourceLinkPort sourceLinks;
    private final ChatProperties properties;
    private final GroundingContextAssembler contextAssembler;
    private final GroundedAnswerComposer answerComposer;
    private final Clock clock;
    private final ChatPublicationLookup publications;

    @Autowired
    public GroundedChatService(
            HybridRetrievalUseCase retrieval,
            CatalogLookup catalog,
            ChatHistoryStore history,
            VerifiedDiagramUseCase diagrams,
            SourceLinkPort sourceLinks,
            ChatProperties properties,
            GroundingContextAssembler contextAssembler,
            GroundedAnswerComposer answerComposer,
            RefusalContextLookup refusalContext,
            Clock clock,
            ChatPublicationLookup publications) {
        this.publications = publications;
        this.refusalContext = refusalContext;
        this.retrieval = retrieval;
        this.catalog = catalog;
        this.history = history;
        this.diagrams = diagrams;
        this.sourceLinks = sourceLinks;
        this.properties = properties;
        this.contextAssembler = contextAssembler;
        this.answerComposer = answerComposer;
        this.clock = clock;
    }

    @Override
    public ChatAnswer ask(ChatCommand command) {
        Map<UUID, String> selectedServices = validateServices(command.serviceIds());
        var turn = history.start(
                command.sessionId(), command.question(), command.serviceIds(), clock.instant());
        var revisions = publications.revisions(command.serviceIds());
        HybridRetrievalResponse retrieved = retrieval.retrieve(new RetrievalRequest(
                command.question(),
                command.serviceIds(),
                properties.retrievalLimit(),
                properties.maxContextCharacters(),
                searchContext(turn.conversation()), command.responseLocale()));
        GroundingContext grounding = contextAssembler.assemble(
                retrieved.results(), retrieved.paths(), command.serviceIds());
        List<RetrievalResult> allGrounded = grounding.results();
        List<GroundingPath> groundingPaths = grounding.paths();
        ChatResponseMode mode = retrieved.directStructuredAnswer()
                ? ChatResponseMode.DIRECT
                : ChatResponseMode.LLM;

        boolean unavailableFlow = retrieved.pathAvailability() != null
                && (retrieved.pathAvailability() != PathAvailability.READY
                        || groundingPaths.isEmpty());
        AnswerMaterial answer = unavailableFlow
                ? AnswerMaterial.insufficient()
                : retrieved.directStructuredAnswer()
                        ? directAnswer(allGrounded)
                        : answerComposer.composeExplanation(
                                command.question(),
                                command.responseLocale(),
                                turn.conversation(),
                                allGrounded,
                                groundingPaths,
                                selectedServices);
        ChatAnswerStatus status = answer.text().equals(INSUFFICIENT_DATA)
                ? ChatAnswerStatus.INSUFFICIENT_DATA
                : ChatAnswerStatus.ANSWERED;
        List<Citation> citations = citations(answer.evidence(), allGrounded);
        VerifiedDiagram diagram = status == ChatAnswerStatus.ANSWERED
                ? diagram(command, answer.relationIds())
                : null;
        RefusalDiagnostics diagnostics = status == ChatAnswerStatus.INSUFFICIENT_DATA
                ? diagnostics(command.serviceIds(), retrieved, unavailableFlow, allGrounded.isEmpty())
                : null;
        // The model runs outside a transaction. Keep the immutable retrieved citations, but
        // never attach a diagram or diagnostic observations from a newer publication.
        if ((diagram != null || diagnostics != null) && !revisions.equals(publications.revisions(command.serviceIds()))) {
            diagram = null;
            if (diagnostics != null) {
                diagnostics = new RefusalDiagnostics(diagnostics.reason(), diagnostics.selectedServiceCount(),
                        diagnostics.minimumConfidence(), List.of(), List.of());
            }
        }
        UUID assistantMessageId = history.appendAssistant(
                turn,
                answer.text(),
                mode,
                status,
                retrieved.projectionAvailability(),
                retrieved.pathAvailability(),
                citations,
                new ChatAnswerDetails(answer.passages(), diagram, diagnostics),
                clock.instant());
        return new ChatAnswer(
                turn.sessionId(),
                assistantMessageId,
                mode,
                status,
                answer.text(),
                answer.evidence().stream().map(this::view).toList(),
                diagram,
                retrieved.projectionAvailability(),
                retrieved.pathAvailability(),
                answer.passages(), diagnostics);
    }

    private RefusalDiagnostics diagnostics(Set<UUID> serviceIds, HybridRetrievalResponse retrieved,
            boolean unavailableFlow, boolean noGroundedResults) {
        double minimum = properties.minimumEvidenceConfidence();
        Map<UUID, Candidate> observations = new LinkedHashMap<>();
        for (RetrievalResult result : retrieved.results()) {
            if (serviceIds.contains(result.serviceId())) {
                collectLowConfidence(result.title(), result.evidence(), minimum, observations);
            }
        }
        for (var path : retrieved.paths()) {
            for (var step : path.steps()) {
                if (serviceIds.contains(GroundingContextAssembler.serviceId(step))) {
                    collectLowConfidence(step.interaction(), step.evidence(), minimum, observations);
                }
            }
        }

        Reason reason;
        if (unavailableFlow) {
            reason = Reason.PATH_UNVERIFIED;
        } else if (retrieved.projectionAvailability() != null
                && retrieved.projectionAvailability() != ProjectionAvailability.READY) {
            reason = Reason.PROJECTION_UNAVAILABLE;
        } else if (noGroundedResults) {
            reason = observations.isEmpty() ? Reason.NO_MATCHING_EVIDENCE : Reason.LOW_CONFIDENCE;
        } else {
            reason = Reason.ANSWER_UNVERIFIED;
        }
        // Prefer the analyzer's specific explanation when a rejected source also has a marker.
        refusalContext.analyzerObservations(serviceIds, OBSERVATION_LIMIT)
                .forEach(item -> observations.put(item.source().evidenceId(), item));
        List<Observation> examples = observations.values().stream().limit(OBSERVATION_LIMIT)
                .map(item -> new Observation(item.kind(), item.label(), view(item.source()))).toList();
        return new RefusalDiagnostics(reason, serviceIds.size(), minimum,
                refusalContext.indexingIssues(serviceIds), examples);
    }

    private static void collectLowConfidence(String label, List<RetrievalEvidence> evidence,
            double minimum, Map<UUID, Candidate> observations) {
        for (var source : evidence) {
            if (source.confidence() < minimum && observations.size() < OBSERVATION_LIMIT) {
                observations.putIfAbsent(source.evidenceId(), new Candidate(Kind.LOW_CONFIDENCE, label, source));
            }
        }
    }

    private static String searchContext(List<ConversationTurn> conversation) {
        if (conversation.isEmpty()) return "";
        ConversationTurn last = conversation.getLast();
        return last.question() + (last.answer() == null ? "" : "\n" + last.answer());
    }

    @Override
    public List<ChatSessionSummary> sessions(int offset, int limit) {
        if (offset < 0 || limit < 1 || limit > 100) {
            throw new ChatRequestException("INVALID_PAGE", "offset must be nonnegative and limit between 1 and 100");
        }
        return history.sessions(offset, limit);
    }

    @Override
    public ChatSessionHistory history(UUID sessionId) {
        if (sessionId == null) {
            throw new ChatRequestException("CHAT_SESSION_NOT_FOUND", "chat session was not found");
        }
        return history.history(sessionId);
    }

    private Map<UUID, String> validateServices(Set<UUID> serviceIds) {
        Map<UUID, String> selected = new LinkedHashMap<>();
        for (UUID serviceId : serviceIds) {
            var service = catalog.findService(serviceId).orElseThrow(() -> new ChatRequestException(
                    "UNKNOWN_SERVICE", "selected service is outside the catalog: " + serviceId));
            if (!service.active()) {
                throw new ChatRequestException(
                        "INACTIVE_SERVICE", "selected service is inactive: " + serviceId);
            }
            selected.put(serviceId, service.name());
        }
        return Map.copyOf(selected);
    }

    private static AnswerMaterial directAnswer(List<RetrievalResult> results) {
        if (results.isEmpty()) {
            return AnswerMaterial.insufficient();
        }
        record PassageKey(String text, String factKey) {}
        Map<PassageKey, Set<UUID>> support = new LinkedHashMap<>();
        for (RetrievalResult result : results) {
            String sentence = GroundedAnswerComposer.sentence(result.content());
            if (!sentence.isBlank() && !result.evidence().isEmpty()) {
                var key = new PassageKey(sentence, result.requiresCompleteEvidence() ? result.key() : null);
                var ids = support.computeIfAbsent(key, ignored -> new LinkedHashSet<>());
                result.evidence().forEach(source -> ids.add(source.evidenceId()));
            }
        }
        List<CitedPassage> passages = support.entrySet().stream()
                .map(entry -> new CitedPassage(entry.getKey().text(), List.copyOf(entry.getValue())))
                .toList();
        String text = GroundedAnswerComposer.join(passages);
        List<RetrievalEvidence> evidence = deduplicateEvidence(
                results.stream().flatMap(result -> result.evidence().stream()).toList());
        return text.isBlank() || evidence.isEmpty()
                ? AnswerMaterial.insufficient()
                : new AnswerMaterial(text, passages, evidence, relationIds(results));
    }

    private static Set<String> relationIds(List<RetrievalResult> results) {
        return results.stream()
                .map(RetrievalResult::relation)
                .filter(Objects::nonNull)
                .map(RetrievedRelation::id)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private static List<Citation> citations(
            List<RetrievalEvidence> evidence,
            List<RetrievalResult> results) {
        Map<UUID, Double> relevance = new LinkedHashMap<>();
        Map<UUID, String> excerpts = new LinkedHashMap<>();
        for (RetrievalResult result : results) {
            for (RetrievalEvidence source : result.evidence()) {
                relevance.merge(source.evidenceId(), result.score(), Math::max);
                excerpts.putIfAbsent(source.evidenceId(), boundedExcerpt(result.content()));
            }
        }
        return evidence.stream()
                .map(source -> new Citation(
                        source,
                        relevance.getOrDefault(source.evidenceId(), source.confidence()),
                        excerpts.get(source.evidenceId())))
                .toList();
    }

    private ChatEvidence view(RetrievalEvidence evidence) {
        String url;
        try {
            url = sourceLinks.create(evidence.provider(), evidence.repositoryUrl(), evidence.commitSha(),
                    evidence.filePath(), evidence.startLine(), evidence.endLine());
        } catch (IllegalArgumentException unsupportedPath) {
            url = null;
        }
        return new ChatEvidence(
                evidence.evidenceId(),
                evidence.repositoryId(),
                evidence.repository(),
                evidence.filePath(),
                evidence.startLine(),
                evidence.endLine(),
                evidence.commitSha(),
                evidence.analyzer(),
                evidence.confidence(),
                url);
    }

    private VerifiedDiagram diagram(ChatCommand command, Set<String> relationIds) {
        if (relationIds.isEmpty() && !explicitDiagramRequest(command.question())) {
            return null;
        }
        try {
            return diagrams.generate(new DiagramCommand(
                            command.question(),
                            command.serviceIds(),
                            DiagramType.AUTO,
                            Set.of(),
                            relationIds))
                    .orElse(null);
        } catch (DiagramRequestException ignored) {
            // Retrieval may contain a relation whose other endpoint is outside the selected scope.
            // A missing diagram must never turn a grounded textual answer into a failure.
            return null;
        }
    }

    private static boolean explicitDiagramRequest(String question) {
        String normalized = question.toLowerCase(java.util.Locale.ROOT);
        return normalized.contains("diagram")
                || normalized.contains("mermaid")
                || normalized.contains("flow")
                || normalized.contains("architecture")
                || normalized.contains("диаграм")
                || normalized.contains("схем");
    }

    private static List<RetrievalEvidence> deduplicateEvidence(List<RetrievalEvidence> evidence) {
        Map<UUID, RetrievalEvidence> unique = new LinkedHashMap<>();
        evidence.forEach(item -> unique.putIfAbsent(item.evidenceId(), item));
        return List.copyOf(unique.values());
    }

    private static String boundedExcerpt(String content) {
        if (content == null || content.isBlank()) {
            return null;
        }
        String value = content.strip();
        return value.length() <= 1_000 ? value : value.substring(0, 999) + "…";
    }

}
