package kz.kazdream.archmind.source.infrastructure.web;

import java.time.Instant;

public record WebhookError(
        Instant timestamp,
        int status,
        String code,
        String message,
        String path) {}
