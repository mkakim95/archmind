package kz.kazdream.archmind.chat.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.chat.domain.ChatAnswerStatus;
import kz.kazdream.archmind.chat.domain.ChatResponseMode;
import kz.kazdream.archmind.chat.domain.ChatSessionHistory;
import kz.kazdream.archmind.linking.domain.PathAvailability;
import kz.kazdream.archmind.linking.domain.ProjectionAvailability;
import kz.kazdream.archmind.retrieval.domain.RetrievalEvidence;

public interface ChatHistoryStore {

    StartedTurn start(UUID requestedSessionId, String question, Set<UUID> serviceIds, Instant at);

    UUID appendAssistant(
            UUID sessionId,
            String content,
            ChatResponseMode mode,
            ChatAnswerStatus status,
            ProjectionAvailability projectionAvailability,
            PathAvailability pathAvailability,
            List<Citation> citations,
            Instant at);

    ChatSessionHistory history(UUID sessionId);

    record StartedTurn(UUID sessionId, UUID userMessageId) {}

    record Citation(RetrievalEvidence evidence, double relevance, String excerpt) {}
}
