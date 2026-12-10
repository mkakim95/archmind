package kz.kazdream.archmind.analysis.support;

import kz.kazdream.archmind.indexing.application.AnalyzerPipeline;

/** Keeps analyzer identities inside the column widths the knowledge store declares. */
public final class AnalysisKeys {

    private static final int MAX_KEY_LENGTH = 500;
    private static final int MAX_DISPLAY_NAME_LENGTH = 500;

    private AnalysisKeys() {}

    public static String boundedKey(String prefix, String semanticIdentity) {
        String key = prefix + semanticIdentity;
        return key.length() <= MAX_KEY_LENGTH
                ? key
                : prefix + "sha256:" + AnalyzerPipeline.sha256(semanticIdentity);
    }

    public static String displayName(String value) {
        return value.length() <= MAX_DISPLAY_NAME_LENGTH
                ? value
                : value.substring(0, MAX_DISPLAY_NAME_LENGTH - 3) + "...";
    }
}
