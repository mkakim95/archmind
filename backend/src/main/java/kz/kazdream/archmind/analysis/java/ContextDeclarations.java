package kz.kazdream.archmind.analysis.java;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import kz.kazdream.archmind.indexing.domain.analysis.AnalysisContribution;
import kz.kazdream.archmind.indexing.domain.analysis.AnalysisInput;
import kz.kazdream.archmind.indexing.domain.analysis.AnalysisInput.State;
import kz.kazdream.archmind.indexing.domain.analysis.ContentDigest;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext;

/** Keep every competing declaration. A partial or conflicting set cannot resolve a lookup. */
final class ContextDeclarations {
    private ContextDeclarations() {}

    static Map<String, List<AnalysisContribution>> grouped(RepositoryAnalysisContext context, String namespace) {
        Map<String, List<AnalysisContribution>> grouped = new TreeMap<>();
        context.contributionsByPath().values().forEach(file -> file.stream()
                .filter(value -> value.namespace().equals(namespace))
                .forEach(value -> grouped.computeIfAbsent(value.key(), key -> new ArrayList<>()).add(value)));
        return grouped;
    }

    static Map<String, String> unique(RepositoryAnalysisContext context, String namespace,
                                     Map<AnalysisInput.Key, AnalysisInput> bindings) {
        Map<String, String> values = new LinkedHashMap<>();
        grouped(context, namespace).forEach((key, candidates) -> {
            var input = input(namespace, key, candidates, List.of());
            bindings.put(input.id(), input);
            if (input.state() == State.RESOLVED) {
                values.put(key, candidates.getFirst().value());
            }
        });
        return values;
    }

    static AnalysisInput input(String namespace, String key, List<AnalysisContribution> candidates,
                               List<AnalysisInput> dependencies) {
        var values = candidates.stream().map(AnalysisContribution::value).distinct().toList();
        var origins = new ArrayList<>(candidates.stream().map(AnalysisContribution::origin).toList());
        StringBuilder signature = new StringBuilder();
        values.stream().filter(java.util.Objects::nonNull).sorted()
                .forEach(value -> AnalysisInput.append(signature, value));
        AnalysisInput.sorted(dependencies).forEach(input -> {
            origins.addAll(input.origins());
            AnalysisInput.append(signature, input.signature());
        });
        State state = values.size() > 1 || dependencies.stream().anyMatch(input -> input.state() == State.AMBIGUOUS)
                ? State.AMBIGUOUS : values.getFirst() == null ? State.UNRESOLVED : State.RESOLVED;
        return new AnalysisInput(namespace, key, state, ContentDigest.sha256(signature.toString()), origins);
    }
}
