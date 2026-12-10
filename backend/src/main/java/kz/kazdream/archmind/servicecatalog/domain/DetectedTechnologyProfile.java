package kz.kazdream.archmind.servicecatalog.domain;

/**
 * Dominant repository technologies detected from an immutable indexed commit.
 *
 * <p>Every property is optional because a detector may not have enough evidence
 * for a category. Values are detector output, not catalog configuration.
 */
public record DetectedTechnologyProfile(
        String language,
        String framework,
        String frameworkVersion,
        String buildTool,
        String detectedAtCommit) {

    private static final int TECHNOLOGY_MAX_LENGTH = 255;

    public DetectedTechnologyProfile {
        language = optionalValue(language, "language", TECHNOLOGY_MAX_LENGTH);
        framework = optionalValue(framework, "framework", TECHNOLOGY_MAX_LENGTH);
        frameworkVersion =
                optionalValue(frameworkVersion, "frameworkVersion", TECHNOLOGY_MAX_LENGTH);
        buildTool = optionalValue(buildTool, "buildTool", TECHNOLOGY_MAX_LENGTH);
        detectedAtCommit = detectedAtCommit == null
                ? null
                : CatalogNormalization.commitSha(detectedAtCommit);

        if (hasDetectedProperties(language, framework, frameworkVersion, buildTool)
                && detectedAtCommit == null) {
            throw invalid("detected technology properties require detectedAtCommit");
        }
        if (frameworkVersion != null && framework == null) {
            throw invalid("frameworkVersion requires framework");
        }
    }

    public static DetectedTechnologyProfile empty() {
        return new DetectedTechnologyProfile(null, null, null, null, null);
    }

    public boolean isEmpty() {
        return !hasDetectedProperties(language, framework, frameworkVersion, buildTool);
    }

    private static boolean hasDetectedProperties(
            String language, String framework, String frameworkVersion, String buildTool) {
        return language != null
                || framework != null
                || frameworkVersion != null
                || buildTool != null;
    }

    private static String optionalValue(String value, String field, int maxLength) {
        if (value == null) {
            return null;
        }
        String normalized = value.trim();
        if (normalized.isEmpty()) {
            throw invalid(field + " must not be blank");
        }
        if (normalized.length() > maxLength) {
            throw invalid(field + " must contain at most " + maxLength + " characters");
        }
        return normalized;
    }

    private static CatalogValidationException invalid(String message) {
        return new CatalogValidationException("INVALID_DETECTED_TECHNOLOGY", message);
    }
}
