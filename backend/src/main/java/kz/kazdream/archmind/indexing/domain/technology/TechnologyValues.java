package kz.kazdream.archmind.indexing.domain.technology;

import java.nio.charset.StandardCharsets;

final class TechnologyValues {

    static final int MAX_CANDIDATE_NAME_LENGTH = 120;
    static final int MAX_VERSION_LENGTH = 120;
    static final int MAX_DETECTOR_NAME_LENGTH = 120;
    static final int MAX_FILE_PATH_LENGTH = 2_000;
    static final int MAX_SIGNALS_PER_FILE = 256;
    static final long MAX_DOMINANCE_WEIGHT = 1_000_000_000L;

    private TechnologyValues() {}

    static String requiredText(String value, String field, int maximumLength) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        String normalized = value.strip();
        if (normalized.length() > maximumLength) {
            throw new IllegalArgumentException(field + " must not exceed " + maximumLength + " characters");
        }
        if (normalized.chars().anyMatch(character -> Character.isISOControl(character))) {
            throw new IllegalArgumentException(field + " must not contain control characters");
        }
        return normalized;
    }

    static String optionalText(String value, String field, int maximumLength) {
        return value == null ? null : requiredText(value, field, maximumLength);
    }

    static String repositoryPath(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("path must not be blank");
        }
        if (value.length() > MAX_FILE_PATH_LENGTH
                || value.getBytes(StandardCharsets.UTF_8).length > MAX_FILE_PATH_LENGTH) {
            throw new IllegalArgumentException("path must not exceed 2000 UTF-8 bytes");
        }
        if (value.chars().anyMatch(character -> Character.isISOControl(character))) {
            throw new IllegalArgumentException("path must not contain control characters");
        }
        return value;
    }
}
