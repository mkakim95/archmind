package kz.kazdream.archmind.indexing.domain.analysis;

public record SemanticChunkCandidate(
        String stableKey,
        int ordinal,
        int startLine,
        int endLine,
        String content,
        String searchableText,
        String contentHash,
        String parserName,
        String parserVersion,
        String chunkerVersion) {

    public SemanticChunkCandidate {
        requireText(stableKey, "stableKey");
        if (ordinal < 0 || startLine < 1 || endLine < startLine) {
            throw new IllegalArgumentException("chunk position is invalid");
        }
        requireText(searchableText, "searchableText");
        if (contentHash == null || !contentHash.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("contentHash must be a lowercase SHA-256");
        }
        requireText(parserName, "parserName");
        requireText(parserVersion, "parserVersion");
        requireText(chunkerVersion, "chunkerVersion");
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
    }
}
