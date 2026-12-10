package kz.kazdream.archmind.chat.domain;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public record ChatSessionHistory(
        UUID sessionId,
        String title,
        String status,
        Set<UUID> selectedServiceIds,
        List<ChatHistoryMessage> messages,
        Instant createdAt,
        Instant updatedAt) {

    public ChatSessionHistory {
        selectedServiceIds = Set.copyOf(selectedServiceIds);
        messages = List.copyOf(messages);
    }
}
