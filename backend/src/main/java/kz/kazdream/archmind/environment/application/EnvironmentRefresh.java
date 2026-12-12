package kz.kazdream.archmind.environment.application;

import java.util.*;
import java.util.function.Predicate;
import kz.kazdream.archmind.environment.application.EnvironmentProjection.*;
import kz.kazdream.archmind.environment.application.port.out.*;
import kz.kazdream.archmind.environment.domain.*;
import kz.kazdream.archmind.environment.infrastructure.persistence.*;
import kz.kazdream.archmind.indexing.domain.analysis.*;
import kz.kazdream.archmind.source.application.port.in.SourceSnapshotDataPort;
import kz.kazdream.archmind.source.domain.SourceRepositorySnapshot;
import org.springframework.stereotype.Service;

@Service
public class EnvironmentRefresh {
    private final JdbcBindingStore bindings;
    private final BindingResolver resolver;
    private final JdbcEnvironmentStore store;
    private final SourceSnapshotDataPort snapshots;
    private final List<DeploymentAnalyzer> adapters;
    private final List<EnvironmentAnalyzer> analyzers;
    private int cursor;

    public EnvironmentRefresh(JdbcBindingStore bindings, BindingResolver resolver, JdbcEnvironmentStore store,
                              SourceSnapshotDataPort snapshots, List<DeploymentAnalyzer> adapters,
                              List<EnvironmentAnalyzer> analyzers) {
        this.bindings = bindings;
        this.resolver = resolver;
        this.store = store;
        this.snapshots = snapshots;
        this.adapters = adapters;
        this.analyzers = analyzers;
    }

    private record Pair(Binding binding, DeploymentAnalyzer adapter, InputRevision app, InputRevision deployment) {}
    private record Plan(String key, String digest, List<Pair> pairs) {}

    public List<String> keys() {
        return bindings.bindings().stream().map(Binding::environment).distinct().sorted().toList();
    }

    private Optional<Plan> plan(String key) {
        var material = new StringBuilder();
        AnalysisInput.append(material, key, "environment-v2");
        analyzers.stream().map(EnvironmentAnalyzer::version).sorted().forEach(v -> AnalysisInput.append(material, v));
        for (var member : store.members(key))
            AnalysisInput.append(material, member.id().toString(), member.name());
        var pairs = new ArrayList<Pair>();
        for (var b : bindings.bindings().stream().filter(b -> b.environment().equals(key))
                .sorted(Comparator.comparing(Binding::id)).toList()) {
            var selected = adapters.stream().filter(a -> a.capability().equals(b.capability())).toList();
            if (selected.size() != 1 || analyzers.isEmpty()) return Optional.empty();
            var adapter = selected.getFirst();
            AnalysisInput.append(material, b.digest(), adapter.version());
            try {
                var inputs = resolver.resolve(b);
                for (var r : inputs) AnalysisInput.append(material, r.repositoryId().toString(),
                        r.branchId().toString(), r.commitSha(), Long.toString(r.generation()));
                pairs.add(new Pair(b, adapter, inputs.getFirst(), inputs.getLast()));
            } catch (BindingResolver.IncompleteInput unavailable) {
                return Optional.empty();
            }
        }
        return pairs.isEmpty() ? Optional.empty() : Optional.of(new Plan(key, ContentDigest.sha256(material.toString()), pairs));
    }

    public Optional<String> requested(String key) { return plan(key).map(Plan::digest); }

    public Optional<EnvironmentProjection> current(String key) {
        return requested(key).flatMap(digest -> store.read(key, digest, true)
                .filter(p -> requested(key).filter(digest::equals).isPresent()));
    }

    public synchronized void sweep() {
        bindings.synchronize();
        var keys = keys();
        if (keys.isEmpty()) return;
        store.prune(Set.copyOf(keys));
        for (int i = 0; i < Math.min(keys.size(), 16); i++) {
            String key = keys.get(cursor++ % keys.size());
            requested(key).ifPresentOrElse(d -> store.request(key, d), () -> store.cancel(key));
        }
    }

    public synchronized boolean runOne() {
        if (keys().isEmpty()) return false;
        var next = store.claim();
        if (next.isEmpty()) return false;
        var claim = next.get();
        try {
            var work = plan(claim.environment()).filter(p -> p.digest().equals(claim.digest()));
            if (work.isEmpty()) store.release(claim, false);
            else {
                var staged = build(work.get());
                store.publish(claim, staged, () -> requested(claim.environment()).filter(claim.digest()::equals).isPresent());
            }
        } catch (RuntimeException failed) {
            store.release(claim, true);
            org.slf4j.LoggerFactory.getLogger(getClass()).warn("Environment refresh deferred key={} error={}",
                    claim.environment(), failed.getClass().getSimpleName());
        }
        return true;
    }

    private EnvironmentProjection build(Plan plan) {
        var edges = new ArrayList<Edge>();
        var gaps = new LinkedHashSet<Gap>();
        var inputs = new LinkedHashSet<InputRevision>();
        var observations = new LinkedHashMap<EnvironmentAnalyzer, List<EnvironmentAnalyzer.Fact>>();
        for (var pair : plan.pairs()) {
            Binding b = pair.binding();
            UUID service = b.applicationService();
            inputs.add(pair.app());
            inputs.add(pair.deployment());
            try {
                var files = snapshot(b.deploymentService(), pair.deployment()).read(path -> pair.adapter().selects(b, path));
                var config = pair.adapter().read(b, files);
                config.diagnostics().forEach(reason -> gaps.add(new Gap(service, reason)));
                if (!config.diagnostics().isEmpty()) continue;
                int before = edges.size();
                var application = snapshot(service, pair.app());
                boolean hasFacts = false;
                for (var analyzer : analyzers) {
                    var app = application.read(path -> analyzer.selects(b, path));
                    boolean complete = true;
                    // Keep the configuration budget independent of optional source analysis.
                    try {
                        app.addAll(application.read(path -> analyzer.selectsSource(b, path)));
                    } catch (UnsupportedInput large) {
                        gaps.add(new Gap(service, "SOURCE_LIMIT"));
                        complete = false;
                    }
                    if (app.isEmpty()) continue;
                    var result = analyzer.resolve(b, app, config.declarations());
                    result.diagnostics().forEach(reason -> gaps.add(new Gap(service, reason)));
                    edges.addAll(result.edges());
                    if (complete && !result.facts().isEmpty()) {
                        observations.computeIfAbsent(analyzer, ignored -> new ArrayList<>()).addAll(result.facts());
                        hasFacts = true;
                    }
                }
                if (edges.size() == before && !hasFacts) gaps.add(new Gap(service, "NO_SUPPORTED_DESTINATION"));
            } catch (UnsupportedInput invalid) {
                gaps.add(new Gap(service, "INPUT_LIMIT"));
            }
        }
        var names = new HashMap<UUID, String>();
        store.members(plan.key()).forEach(m -> names.put(m.id(), m.name()));
        var journeys = observations.entrySet().stream()
                .flatMap(entry -> entry.getKey().link(entry.getValue(), names).stream()).toList();
        return new EnvironmentProjection(plan.key(), plan.digest(), List.copyOf(inputs), edges, List.copyOf(gaps), journeys);
    }

    private static class UnsupportedInput extends RuntimeException {}

    private Snapshot snapshot(UUID service, InputRevision input) {
        var source = store.source(input);
        var snapshot = snapshots.load(source.coordinates(), input.commitSha());
        if (!snapshot.targetCommit().sha().equals(input.commitSha())) throw new IllegalStateException();
        return new Snapshot(service, input, source.branch(), snapshot);
    }

    private record Snapshot(UUID service, InputRevision input, String branch, SourceRepositorySnapshot snapshot) {
        List<IndexingFileInput> read(Predicate<String> selects) {
            var files = new ArrayList<IndexingFileInput>();
            long bytes = 0;
            for (String path : snapshot.paths()) {
                if (!selects.test(path)) continue;
                if (files.size() >= 128) throw new UnsupportedInput();
                var file = new IndexingFileInput(service, input.repositoryId(), branch, path,
                        input.commitSha(), snapshot.content(path));
                bytes += file.byteSize();
                if (file.isBinary() || file.byteSize() > 524288 || bytes > 4194304) throw new UnsupportedInput();
                files.add(file);
            }
            return files;
        }
    }
}
