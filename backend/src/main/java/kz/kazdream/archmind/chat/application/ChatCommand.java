package kz.kazdream.archmind.chat.application;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

public record ChatCommand(
        UUID sessionId,
        String question,
        Set<UUID> serviceIds,
        String responseLocale) {

    private static final Pattern LANGUAGE_TAG =
            Pattern.compile("^[A-Za-z]{2,8}(?:-[A-Za-z0-9]{1,8})*$");

    public ChatCommand(UUID sessionId, String question, Set<UUID> serviceIds) {
        this(sessionId, question, serviceIds, "und");
    }

    public ChatCommand {
        if (question == null || question.isBlank() || question.length() > 8_000) {
            throw new ChatRequestException(
                    "INVALID_QUESTION", "question must contain between 1 and 8000 characters");
        }
        question = question.strip();
        if (serviceIds == null || serviceIds.isEmpty() || serviceIds.size() > 50
                || serviceIds.stream().anyMatch(java.util.Objects::isNull)) {
            throw new ChatRequestException(
                    "INVALID_SERVICE_SELECTION", "between 1 and 50 selected service identifiers are required");
        }
        serviceIds = Set.copyOf(new LinkedHashSet<>(serviceIds));
        responseLocale = normalizeLocale(responseLocale);
    }

    private static String normalizeLocale(String supplied) {
        if (supplied == null || supplied.isBlank()) {
            return "und";
        }
        String value = supplied.strip();
        if (value.length() > 35 || !LANGUAGE_TAG.matcher(value).matches()) {
            throw new ChatRequestException(
                    "INVALID_RESPONSE_LOCALE", "response locale must be a valid BCP 47 language tag");
        }
        String normalized = Locale.forLanguageTag(value).toLanguageTag();
        if (normalized.equals("und") && !value.equalsIgnoreCase("und")) {
            throw new ChatRequestException(
                    "INVALID_RESPONSE_LOCALE", "response locale must be a valid BCP 47 language tag");
        }
        return normalized;
    }
}
