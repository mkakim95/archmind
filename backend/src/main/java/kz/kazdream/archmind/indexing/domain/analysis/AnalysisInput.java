package kz.kazdream.archmind.indexing.domain.analysis;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** A lookup, including unsuccessful lookups. Only its digest and source locations leave the adapter. */
public record AnalysisInput(String namespace, String key, State state, String digest, List<Origin> origins) {
    public enum State { MISSING, AMBIGUOUS, UNRESOLVED, RESOLVED }
    public record Key(String namespace, String key) {}

    public record Origin(UUID repositoryId, String commitSha, String path, int startLine, int endLine,
                         String analyzerName, String analyzerVersion) {
        public Origin {
            Objects.requireNonNull(repositoryId);
            Objects.requireNonNull(commitSha);
            Objects.requireNonNull(path);
            if (startLine < 1 || endLine < startLine) {
                throw new IllegalArgumentException("Invalid input range");
            }
        }
    }

    public AnalysisInput {
        origins = origins.stream().distinct().sorted(Comparator.comparing(Origin::path)
                .thenComparingInt(Origin::startLine).thenComparingInt(Origin::endLine)
                .thenComparing(Origin::repositoryId).thenComparing(Origin::commitSha)
                .thenComparing(Origin::analyzerName).thenComparing(Origin::analyzerVersion)).toList();
        if ((state == State.MISSING) != origins.isEmpty()) {
            throw new IllegalArgumentException("Only missing inputs have no origin");
        }
    }

    public static AnalysisInput missing(String namespace, String key) {
        return new AnalysisInput(namespace, key, State.MISSING, ContentDigest.sha256("missing"), List.of());
    }

    public Key id() {
        return new Key(namespace, key);
    }

    /** Pin citations to commits, but permit reuse of the same observation at an identical path and range. */
    public String signature() {
        var value = new StringBuilder();
        append(value, namespace, key, state.name(), digest);
        origins.forEach(origin -> append(value, origin.repositoryId().toString(), origin.path(),
                Integer.toString(origin.startLine()), Integer.toString(origin.endLine()),
                origin.analyzerName(), origin.analyzerVersion()));
        return ContentDigest.sha256(value.toString());
    }

    public static List<AnalysisInput> sorted(Collection<AnalysisInput> inputs) {
        return inputs.stream().distinct().sorted(Comparator.comparing(AnalysisInput::namespace)
                .thenComparing(AnalysisInput::key).thenComparing(AnalysisInput::signature)).toList();
    }

    public static void append(StringBuilder target, String... fields) {
        for (String field : fields) {
            target.append(field.length()).append(':').append(field);
        }
    }
}
