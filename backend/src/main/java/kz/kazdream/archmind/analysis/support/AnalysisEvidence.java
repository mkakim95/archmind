package kz.kazdream.archmind.analysis.support;

import java.util.Objects;
import kz.kazdream.archmind.indexing.application.AnalyzerPipeline;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedEvidence;

/** Creates source evidence with the canonical analyzer fingerprint. */
public final class AnalysisEvidence {

    private AnalysisEvidence() {}

    public static AnalyzedEvidence forFile(
            String analyzerName,
            String analyzerVersion,
            String filePath,
            int startLine,
            int endLine,
            double confidence,
            String discriminator) {
        String fingerprint = AnalyzerPipeline.sha256(String.join(
                ":",
                analyzerName,
                analyzerVersion,
                filePath,
                Integer.toString(startLine),
                Integer.toString(endLine),
                Objects.requireNonNullElse(discriminator, "")));
        return new AnalyzedEvidence(
                startLine,
                Math.max(startLine, endLine),
                analyzerName,
                analyzerVersion,
                confidence,
                fingerprint);
    }
}
