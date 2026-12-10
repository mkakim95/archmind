package kz.kazdream.archmind.analysis.java;

import java.util.LinkedHashMap;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedEvidence;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;

/** Fact metadata helpers whose output is part of the Java REST analyzer contract. */
final class JavaRestFactSupport {

    private JavaRestFactSupport() {
    }

    static AnalyzedEvidence evidence(
            IndexingFileInput file,
            int startLine,
            int endLine,
            double confidence,
            String discriminator) {
        return RestAnalysisSupport.evidence(
                JavaRestFileAnalyzer.ANALYZER_NAME,
                JavaRestFileAnalyzer.VERSION,
                file.path(),
                startLine,
                endLine,
                confidence,
                discriminator);
    }

    static LinkedHashMap<String, Object> linkedAttributes(Object... pairs) {
        if (pairs.length % 2 != 0) {
            throw new IllegalArgumentException("attribute pairs must be even");
        }
        LinkedHashMap<String, Object> attributes = new LinkedHashMap<>();
        for (int index = 0; index < pairs.length; index += 2) {
            if (pairs[index + 1] != null) {
                attributes.put((String) pairs[index], pairs[index + 1]);
            }
        }
        return attributes;
    }
}
