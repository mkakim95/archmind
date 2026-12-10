package kz.kazdream.archmind.chat.domain;

import java.time.Instant;
import java.util.UUID;

public record ChatSessionSummary(UUID sessionId, String title, Instant updatedAt) {}
