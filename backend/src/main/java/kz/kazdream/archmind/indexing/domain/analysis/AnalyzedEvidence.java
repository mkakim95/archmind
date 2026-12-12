package kz.kazdream.archmind.indexing.domain.analysis;

import java.util.List;
import java.util.stream.Stream;

public record AnalyzedEvidence(
        int startLine,
        int endLine,
        String analyzerName,
        String analyzerVersion,
        double confidence,
        String fingerprint,
        List<AnalysisInput> inputs) {

    public AnalyzedEvidence(int startLine, int endLine, String analyzerName, String analyzerVersion,
                            double confidence, String fingerprint) {
        this(startLine, endLine, analyzerName, analyzerVersion, confidence, fingerprint, List.of());
    }

    public AnalyzedEvidence withInputs(List<AnalysisInput> additional) {
        if (additional.isEmpty()) {
            return this;
        }
        var all = AnalysisInput.sorted(Stream.concat(inputs.stream(), additional.stream()).toList());
        StringBuilder signature = new StringBuilder(fingerprint);
        all.forEach(input -> signature.append(input.signature()));
        return new AnalyzedEvidence(startLine, endLine, analyzerName, analyzerVersion, confidence,
                ContentDigest.sha256(signature.toString()), all);
    }

    public List<AnalysisInput.Origin> origins() {
        return inputs.stream().filter(input -> input.state() == AnalysisInput.State.RESOLVED)
                .flatMap(input -> input.origins().stream()).distinct().toList();
    }

    public AnalyzedEvidence {
        inputs = List.copyOf(inputs);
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
