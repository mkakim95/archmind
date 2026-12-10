package kz.kazdream.archmind.analysis.java;

interface JavaEventDataCapabilityExtractor {

    void extract(
            JavaEventDataExtractionInput input,
            JavaAnalysisCollector facts);

    default void contributeContext(JavaEventDataContextInput input) {
    }
}
