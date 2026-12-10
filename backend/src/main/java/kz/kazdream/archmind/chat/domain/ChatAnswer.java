package kz.kazdream.archmind.chat.domain;

import java.util.List;
import java.util.UUID;
import kz.kazdream.archmind.diagram.domain.VerifiedDiagram;
import kz.kazdream.archmind.linking.domain.PathAvailability;
import kz.kazdream.archmind.linking.domain.ProjectionAvailability;

public record ChatAnswer(
        UUID sessionId,
        UUID messageId,
        ChatResponseMode mode,
        ChatAnswerStatus status,
        String answer,
        List<ChatEvidence> evidence,
        VerifiedDiagram diagram,
        ProjectionAvailability projectionAvailability,
        PathAvailability pathAvailability,
        List<CitedPassage> passages,
        RefusalDiagnostics diagnostics) {

    public ChatAnswer {
        evidence = List.copyOf(evidence);
        passages = List.copyOf(passages);
    }

    public ChatAnswer(
            UUID sessionId,
            UUID messageId,
            ChatResponseMode mode,
            ChatAnswerStatus status,
            String answer,
            List<ChatEvidence> evidence) {
        this(sessionId, messageId, mode, status, answer, evidence, null, null, null, List.of(), null);
    }

    public ChatAnswer(
            UUID sessionId,
            UUID messageId,
            ChatResponseMode mode,
            ChatAnswerStatus status,
            String answer,
            List<ChatEvidence> evidence,
            VerifiedDiagram diagram) {
        this(sessionId, messageId, mode, status, answer, evidence, diagram, null, null, List.of(), null);
    }
}
