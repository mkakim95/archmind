package kz.kazdream.archmind.web;

import java.time.Instant;
import java.util.Map;

/** Shared JSON error body returned by every module's REST exception handler. */
public record ApiError(
        Instant timestamp,
        int status,
        String code,
        String message,
        String path,
        Map<String, String> fieldErrors) {}
