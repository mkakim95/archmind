package kz.kazdream.archmind.chat.domain;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.linking.domain.PathAvailability;
import kz.kazdream.archmind.linking.domain.ProjectionAvailability;

public record ChatHistoryMessage(
        UUID id,
        long sequence,
        String role,
        String content,
        ChatResponseMode mode,
        ChatAnswerStatus status,
        Set<UUID> selectedServiceIds,
        List<ChatEvidence> evidence,
        ProjectionAvailability projectionAvailability,
        PathAvailability pathAvailability,
        Instant createdAt,
        ChatAnswerDetails details) {

    public ChatHistoryMessage {
        selectedServiceIds = Set.copyOf(selectedServiceIds);
        evidence = List.copyOf(evidence);
    }

    public ChatHistoryMessage(
            UUID id,
            long sequence,
            String role,
            String content,
            ChatResponseMode mode,
            ChatAnswerStatus status,
            Set<UUID> selectedServiceIds,
            List<ChatEvidence> evidence,
            Instant createdAt) {
        this(id, sequence, role, content, mode, status, selectedServiceIds, evidence, null, null, createdAt, null);
    }
}
