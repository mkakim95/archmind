package kz.kazdream.archmind.indexing.domain.analysis;

/** One adapter-sanitized declaration. A null value explicitly blocks resolution. */
public record AnalysisContribution(String namespace, String key, String value, AnalysisInput.Origin origin) {
    public AnalysisInput.Key id() {
        return new AnalysisInput.Key(namespace, key);
    }
}
