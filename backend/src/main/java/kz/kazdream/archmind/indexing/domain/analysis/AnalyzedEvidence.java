package kz.kazdream.archmind.indexing.domain.analysis;

public record AnalyzedEvidence(
        int startLine,
        int endLine,
        String analyzerName,
        String analyzerVersion,
        double confidence,
        String fingerprint) {

    public AnalyzedEvidence {
        if (startLine < 1 || endLine < startLine) {
            throw new IllegalArgumentException("evidence line range is invalid");
        }
        requireText(analyzerName, "analyzerName");
        requireText(analyzerVersion, "analyzerVersion");
        if (confidence < 0 || confidence > 1) {
            throw new IllegalArgumentException("confidence must be between 0 and 1");
        }
        if (fingerprint == null || !fingerprint.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("fingerprint must be a lowercase SHA-256");
        }
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
    }
}
