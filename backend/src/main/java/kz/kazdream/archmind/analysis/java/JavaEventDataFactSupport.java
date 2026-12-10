package kz.kazdream.archmind.analysis.java;

import java.util.LinkedHashMap;
import java.util.Map;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedEvidence;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;

/** Fact metadata helpers whose output is part of the Java event/data analyzer contract. */
final class JavaEventDataFactSupport {

    private JavaEventDataFactSupport() {
    }

    static AnalyzedEvidence evidence(
            IndexingFileInput file,
            int start,
            int end,
            double confidence,
            String discriminator) {
        return RestAnalysisSupport.evidence(
                JavaEventDataFileAnalyzer.ANALYZER_NAME,
                JavaEventDataFileAnalyzer.VERSION,
                file.path(),
                start,
                end,
                confidence,
                discriminator);
    }

    static Map<String, Object> linkedAttributes(Object... entries) {
        Map<String, Object> attributes = new LinkedHashMap<>();
        for (int index = 0; index < entries.length; index += 2) {
            attributes.put((String) entries[index], entries[index + 1]);
        }
        return attributes;
    }
}
