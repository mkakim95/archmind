package kz.kazdream.archmind.indexing.application.port.out;

/** Classifies repository-relative paths without reading their contents. */
public interface SourceScopeClassifier {

    enum SourceRole { PRODUCTION, TEST, GENERATED, EXAMPLE, UNKNOWN }

    /** Return UNKNOWN when this adapter does not recognize the layout. */
    SourceRole classify(String path);

    /** Change this identifier when the rules change to invalidate the previous policy. */
    default String policyVersion() {
        return getClass().getName();
    }
}
