package kz.kazdream.archmind.indexing.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import kz.kazdream.archmind.analysis.java.JavaSourceScopeClassifier;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import kz.kazdream.archmind.analysis.asyncapi.AsyncApiFileAnalyzer;
import kz.kazdream.archmind.source.application.port.in.SourceChangeDataPort;
import kz.kazdream.archmind.source.application.port.in.SourceSnapshotDataPort;
import kz.kazdream.archmind.source.application.port.out.SourceClientException;
import kz.kazdream.archmind.source.application.port.out.SourceFailureType;
import kz.kazdream.archmind.source.domain.SourceChangeEvent;
import kz.kazdream.archmind.source.domain.SourceProvider;
import kz.kazdream.archmind.source.domain.SourceChangeSet;
import kz.kazdream.archmind.source.domain.SourceChangeType;
import kz.kazdream.archmind.source.domain.SourceChangedFileContent;
import kz.kazdream.archmind.source.domain.SourceCommit;
import kz.kazdream.archmind.source.domain.SourceFileChange;
import kz.kazdream.archmind.source.domain.SourceRepositorySnapshot;
import kz.kazdream.archmind.indexing.application.port.out.IndexingAnalysisContextStore;
import kz.kazdream.archmind.indexing.application.port.out.IndexingFileStore;
import kz.kazdream.archmind.indexing.application.port.out.IndexingJobRepository;
import kz.kazdream.archmind.indexing.application.port.out.IndexStage;
import kz.kazdream.archmind.indexing.domain.analysis.StagedReplacement;
import tools.jackson.databind.ObjectMapper;
import kz.kazdream.archmind.indexing.application.port.out.RepositoryContextCollector;
import kz.kazdream.archmind.indexing.domain.IndexingFailure;
import kz.kazdream.archmind.indexing.domain.IndexingJob;
import kz.kazdream.archmind.indexing.domain.IndexingJobStatus;
import kz.kazdream.archmind.indexing.domain.IndexingJobType;
import kz.kazdream.archmind.indexing.domain.IndexingProgress;
import kz.kazdream.archmind.indexing.domain.IndexingTrigger;
import kz.kazdream.archmind.indexing.domain.analysis.FileAnalysisResult;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext;
import kz.kazdream.archmind.indexing.domain.technology.FileTechnologyDetection;
import kz.kazdream.archmind.indexing.infrastructure.IndexingProperties;
import kz.kazdream.archmind.llm.EmbeddingProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.util.unit.DataSize;

class SingleIndexingWorkerTest {

    private static final Instant NOW = Instant.parse("2026-07-21T12:00:00Z");
    private static final String BEFORE = "a".repeat(40);
    private static final String AFTER = "b".repeat(40);

    private IndexingJobLifecycle lifecycle;
    private IndexingJobRepository jobs;
    private IndexingFileStore files;
    private IndexingAnalysisContextStore analysisContexts;
    private IndexStage stage;
    private final ObjectMapper mapper = new ObjectMapper();
    private SourceChangeDataPort changes;
    private SourceSnapshotDataPort snapshots;
    private AnalyzerPipeline analyzers;
    private TechnologyDetectionPipeline technologies;
    private SingleIndexingWorker worker;
    private final Map<String, Integer> reads = new ConcurrentHashMap<>();

    private static String contextSignature() {
        var policy = IndexingFileFilter.from(IndexingProperties.Exclusions.none(), List.of(new JavaSourceScopeClassifier()));
        return AnalyzerPipeline.sha256("analysis:detectors:" + policy.signature());
    }

    @BeforeEach
    void setUp() {
        lifecycle = mock(IndexingJobLifecycle.class);
        jobs = mock(IndexingJobRepository.class);
        files = mock(IndexingFileStore.class);
        analysisContexts = mock(IndexingAnalysisContextStore.class);
        stage = mock(IndexStage.class);
        when(stage.tryDelete(any(), any(), anyString())).thenReturn(true);
        when(stage.tryReplace(any(), any(), anyString(), anyString())).thenReturn(true);
        changes = mock(SourceChangeDataPort.class);
        snapshots = mock(SourceSnapshotDataPort.class);
        analyzers = mock(AnalyzerPipeline.class);
        technologies = mock(TechnologyDetectionPipeline.class);
        when(technologies.detectorVersion(any())).thenReturn("unsupported");
        when(technologies.detect(any())).thenAnswer(invocation -> {
            IndexingFileInput file = invocation.getArgument(0);
            return FileTechnologyDetection.empty(file.path());
        });
        when(analysisContexts.loadAnalysisContext(any(), any())).thenReturn(RepositoryAnalysisContext.empty());
        when(analyzers.contextCollector()).thenReturn(RepositoryContextCollector.none());
        when(analyzers.contextSignature()).thenReturn("analysis");
        when(technologies.contextSignature()).thenReturn("detectors");
        when(analyzers.mergeContext(any(), any())).thenAnswer(call ->
                call.<RepositoryAnalysisContext>getArgument(0).merge(call.getArgument(1)));
        worker = worker(DataSize.ofMegabytes(16));
    }

    private SingleIndexingWorker worker(DataSize snapshotContentCache) {
        return worker(
                snapshotContentCache,
                IndexingProperties.Exclusions.none(),
                IndexingProperties.FileFailureTolerance.none());
    }

    private SingleIndexingWorker worker(
            DataSize snapshotContentCache,
            IndexingProperties.Exclusions exclusions,
            IndexingProperties.FileFailureTolerance fileFailureTolerance) {
        return worker(
                snapshotContentCache,
                exclusions,
                fileFailureTolerance,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private SingleIndexingWorker worker(
            DataSize snapshotContentCache,
            IndexingProperties.Exclusions exclusions,
            IndexingProperties.FileFailureTolerance fileFailureTolerance,
            Clock clock) {
        return new SingleIndexingWorker(
                lifecycle,
                jobs,
                files,
                analysisContexts,
                stage,
                mapper,
                changes,
                snapshots,
                analyzers,
                technologies,
                List.of(new JavaSourceScopeClassifier()),
                new IndexingProperties(
                        Duration.ofMinutes(2),
                        Duration.ofSeconds(2),
                        Duration.ofSeconds(30),
                        5,
                        true,
                        snapshotContentCache,
                        4,
                        exclusions,
                        fileFailureTolerance,
                        EmbeddingProperties.APPROVED_MODEL),
                clock);
    }

    @Test
    void fallsBackOnceBeforeReadingAnIncompleteDiffAndExcludesFixturesFromBothPasses() {
        var job = job(IndexingJobType.INCREMENTAL);
        when(lifecycle.claimNext()).thenReturn(Optional.of(job));
        when(changes.load(any())).thenReturn(new SourceChangeSet(event(job), new SourceCommit(AFTER, NOW, NOW),
                List.of(new SourceFileChange(SourceChangeType.DELETED, "keep", "keep")), false,
                path -> { throw new AssertionError("incomplete diff read"); }));
        when(snapshots.load(job.repository(), AFTER)).thenReturn(snapshot(Map.of(
                "src/main/java/Test.java", "class Test {}",
                "src/test/java/Test.java", "class Test {}",
                "src/test/resources/application.properties", "property=ignored")));
        when(files.findActivePaths(job.repositoryId())).thenReturn(List.of("src/test/java/Test.java"));
        when(analyzers.contextCollector()).thenReturn(acceptingCollector(path -> true));
        when(analyzers.parserVersion(any(), any())).thenReturn("pipeline@1");
        when(analyzers.analyze(any(), any())).thenReturn(FileAnalysisResult.empty());
        worker.runOne();
        verify(changes).load(any());
        verify(snapshots).load(job.repository(), AFTER);
        assertThat(reads).containsExactlyEntriesOf(Map.of("src/main/java/Test.java", 1));
        verify(stage).tryDelete(job.id(), job.claimToken(), "src/test/java/Test.java");
        verify(stage, never()).tryDelete(any(), any(), eq("keep"));
        verify(lifecycle).analysisCompleted(eq(job), any());
    }

    @Test
    void excludedRenameRetiresBothPathsWithoutDownloadingTheDestination() {
        var job = job(IndexingJobType.INCREMENTAL);
        when(lifecycle.claimNext()).thenReturn(Optional.of(job));
        when(changes.load(any())).thenReturn(new SourceChangeSet(event(job), new SourceCommit(AFTER, NOW, NOW),
                List.of(new SourceFileChange(SourceChangeType.RENAMED, "old.java", "src/test/java/Test.java")), true,
                path -> { throw new AssertionError("excluded content read"); }));
        worker.runOne();
        verify(stage).tryDelete(job.id(), job.claimToken(), "old.java");
        verify(stage).tryDelete(job.id(), job.claimToken(), "src/test/java/Test.java");
        verify(lifecycle).analysisCompleted(eq(job), any());
    }

    @Test
    void renewsTheLeaseDuringSlowProviderDiscovery() {
        var job = job(IndexingJobType.FULL);
        var beat = new java.util.concurrent.CountDownLatch(1);
        when(lifecycle.claimNext()).thenReturn(Optional.of(job));
        when(jobs.heartbeat(eq(job.id()), eq(job.claimToken()), any(), any())).thenAnswer(call -> {
            beat.countDown();
            return false;
        });
        when(snapshots.load(job.repository(), AFTER)).thenAnswer(call -> {
            assertThat(beat.await(4, TimeUnit.SECONDS)).isTrue();
            return snapshot(Map.of());
        });
        worker = worker(DataSize.ofMegabytes(1), IndexingProperties.Exclusions.none(),
                IndexingProperties.FileFailureTolerance.none(), Clock.systemUTC());
        worker.runOne();
        verify(lifecycle).analysisCompleted(eq(job), any());
    }

    @Test
    void analyzesOnlyChangedContentAndPreservesAllDiffSemantics() {
        IndexingJob job = job(IndexingJobType.INCREMENTAL);
        when(lifecycle.claimNext()).thenReturn(Optional.of(job));
        when(changes.load(any(SourceChangeEvent.class))).thenReturn(new SourceChangeSet(
                event(job),
                new SourceCommit(AFTER, NOW.minusSeconds(60), NOW),
                List.of(
                        changed(SourceChangeType.ADDED, "src/New.java", "src/New.java", "class New {}"),
                        changed(SourceChangeType.MODIFIED, "src/Same.java", "src/Same.java", "class Same {}"),
                        changed(SourceChangeType.DELETED, "src/Old.java", "src/Old.java", null),
                        changed(SourceChangeType.RENAMED, "src/A.java", "src/B.java", "class B {}"))));
        when(analyzers.parserVersion(any(), any())).thenReturn("pipeline@1");
        when(analyzers.analyze(any(), any())).thenReturn(FileAnalysisResult.empty());
        when(files.findCurrent(eq(job.repositoryId()), anyString())).thenReturn(Optional.empty());
        when(files.findCurrent(job.repositoryId(), "src/Same.java"))
                .thenReturn(Optional.of(new IndexingFileStore.CurrentFile(
                        UUID.randomUUID(),
                        AnalyzerPipeline.sha256("class Same {}"),
                        "pipeline@1;technology=unsupported;context=" + contextSignature())));

        assertThat(worker.runOne()).isTrue();

        verify(analyzers, org.mockito.Mockito.times(2)).analyze(any(), any());
        verify(stage).tryDelete(job.id(), job.claimToken(), "src/Old.java");
        verify(stage).tryDelete(job.id(), job.claimToken(), "src/A.java");
        verify(stage).tryReplace(eq(job.id()), eq(job.claimToken()), eq("src/B.java"), anyString());
        verify(files, never()).removeUnsupportedFacts(any());
        ArgumentCaptor<IndexingProgress> progress = ArgumentCaptor.forClass(IndexingProgress.class);
        verify(lifecycle).analysisCompleted(eq(job), progress.capture());
        assertThat(progress.getValue())
                .isEqualTo(new IndexingProgress(4, 2, 1, 1, 0));
        verify(snapshots, never()).load(any(), anyString());
    }

    @Test
    void changingOrRemovingAReferencedMessageReplacesEvidenceInTheUnchangedContract() {
        String contract = """
                asyncapi: 2.6.0
                info: {title: Fixture, version: '1'}
                channels:
                  updates:
                    publish:
                      operationId: publishUpdate
                      message:
                        $ref: './messages.yaml#/update'
                """;
        String oldMessages = "update: {name: OldUpdate, payload: {type: object}}";
        String newMessages = "update: {name: NewUpdate, payload: {type: object}}";
        analyzers = new AnalyzerPipeline(List.of(new SourceTextFileAnalyzer(), new AsyncApiFileAnalyzer()));
        worker = worker(DataSize.ofMegabytes(1));
        IndexingJob full = job(IndexingJobType.FULL, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                null, "9".repeat(40));
        IndexingJob restored = withCommit(full, full.targetCommitSha(), BEFORE);
        IndexingJob change = withCommit(full, BEFORE, AFTER);
        IndexingJob removal = withCommit(full, AFTER, "c".repeat(40));
        when(lifecycle.claimNext()).thenReturn(Optional.of(full), Optional.of(restored), Optional.of(change),
                Optional.of(removal));
        Map<String, FileAnalysisResult> active = new HashMap<>();
        Map<String, IndexingFileStore.CurrentFile> current = new HashMap<>();
        Map<String, String> evidenceCommits = new HashMap<>();
        when(files.findActiveSnapshotInputs(any())).thenAnswer(call -> current.keySet().stream()
                .filter(path -> current.get(path).parserVersion().startsWith(IndexingFileStore.SNAPSHOT_VERSION_PREFIX))
                .toList());
        when(files.findCurrent(any(), anyString())).thenAnswer(call ->
                Optional.ofNullable(current.get(call.getArgument(1))));
        when(stage.tryReplace(any(), any(), anyString(), anyString())).thenAnswer(call -> {
            var payload = mapper.readValue((String) call.getArgument(3), StagedReplacement.class);
            var input = payload.file();
            current.put(input.path(), new IndexingFileStore.CurrentFile(
                    UUID.randomUUID(), input.contentHash(), payload.parserVersion()));
            active.put(input.path(), payload.analysis());
            evidenceCommits.put(input.path(), input.commitSha());
            return true;
        });
        String oversizedExpansion = "update:\n  oneOf:\n" + "    - {name: Alternative}\n".repeat(4097);
        when(snapshots.load(any(), eq(full.targetCommitSha()))).thenReturn(SourceRepositorySnapshot.streamed(
                new SourceCommit(full.targetCommitSha(), NOW, NOW), List.of("contract.yml", "messages.yaml"),
                path -> path.equals("contract.yml") ? contract : oversizedExpansion));
        when(snapshots.load(any(), eq(BEFORE))).thenReturn(SourceRepositorySnapshot.streamed(
                new SourceCommit(BEFORE, NOW, NOW), List.of("contract.yml", "messages.yaml"),
                path -> path.equals("contract.yml") ? contract : oldMessages));
        when(snapshots.load(any(), eq(AFTER))).thenReturn(SourceRepositorySnapshot.streamed(
                new SourceCommit(AFTER, NOW, NOW), List.of("contract.yml", "messages.yaml", "unrelated.txt", "other.yml"),
                path -> {
                    assertThat(path).isIn("contract.yml", "other.yml");
                    return path.equals("contract.yml") ? contract : "settings: true";
                }));
        when(snapshots.load(any(), eq(removal.targetCommitSha()))).thenReturn(SourceRepositorySnapshot.streamed(
                new SourceCommit(removal.targetCommitSha(), NOW, NOW), List.of("contract.yml"), path -> contract));
        when(changes.load(any())).thenReturn(new SourceChangeSet(event(restored), new SourceCommit(BEFORE, NOW, NOW),
                List.of(changed(SourceChangeType.MODIFIED, "messages.yaml", "messages.yaml", oldMessages))),
                new SourceChangeSet(event(change), new SourceCommit(AFTER, NOW, NOW),
                List.of(changed(SourceChangeType.MODIFIED, "messages.yaml", "messages.yaml", newMessages))),
                new SourceChangeSet(event(removal), new SourceCommit(removal.targetCommitSha(), NOW, NOW),
                        List.of(changed(SourceChangeType.DELETED, "messages.yaml", "messages.yaml", null))));

        worker.runOne();
        assertThat(active.get("contract.yml").nodes()).isEmpty();
        assertThat(active.get("messages.yaml").nodes()).isEmpty();
        worker.runOne();
        assertThat(active.get("contract.yml").nodes()).isNotEmpty()
                .allMatch(node -> node.attributesJson().contains("OldUpdate"));
        String oldKey = active.get("contract.yml").nodes().getFirst().stableKey();
        worker.runOne();
        assertThat(evidenceCommits).containsEntry("contract.yml", AFTER).containsEntry("messages.yaml", AFTER);
        assertThat(active).doesNotContainKey("other.yml");
        var declarations = active.get("contract.yml").nodes();
        assertThat(declarations).isNotEmpty().allMatch(node -> node.attributesJson().contains("NewUpdate"));
        var changedKey = declarations.getFirst().stableKey();
        assertThat(changedKey).isNotEqualTo(oldKey);
        assertThat(active.get("messages.yaml").nodes()).isNotEmpty().allMatch(node ->
                node.stableKey().equals(changedKey) && node.evidence().startLine() == 1);
        worker.runOne();
        verify(stage).tryDelete(removal.id(), removal.claimToken(), "messages.yaml");
        assertThat(active.get("contract.yml").nodes()).isNotEmpty().allMatch(node ->
                !node.stableKey().equals(changedKey) && node.attributesJson().contains("\"messageName\":null"));
    }

    @Test
    void ordinaryYamlChangeWithoutAnIndexedContractStaysOnTheIncrementalPath() {
        IndexingJob job = job(IndexingJobType.INCREMENTAL);
        analyzers = new AnalyzerPipeline(List.of(new SourceTextFileAnalyzer(), new AsyncApiFileAnalyzer()));
        worker = worker(DataSize.ofMegabytes(1));
        when(lifecycle.claimNext()).thenReturn(Optional.of(job));
        when(changes.load(any())).thenReturn(new SourceChangeSet(event(job), new SourceCommit(AFTER, NOW, NOW),
                List.of(changed(SourceChangeType.ADDED, "ordinary.yml", "ordinary.yml", "name: fixture"))));

        worker.runOne();

        verify(snapshots, never()).load(any(), anyString());
        verify(lifecycle).analysisCompleted(eq(job), argThat(progress -> progress.processedFiles() == 1));
    }

    private static IndexingJob withCommit(IndexingJob base, String before, String after) {
        return job(before == null ? IndexingJobType.FULL : IndexingJobType.INCREMENTAL,
                base.serviceId(), base.repositoryId(), base.branchId(), before, after);
    }

    @Test
    void parserVersionChangeForcesReanalysisEvenWhenContentHashMatches() {
        IndexingJob job = job(IndexingJobType.INCREMENTAL);
        when(lifecycle.claimNext()).thenReturn(Optional.of(job));
        when(changes.load(any())).thenReturn(new SourceChangeSet(
                event(job),
                new SourceCommit(AFTER, NOW, NOW),
                List.of(changed(
                        SourceChangeType.MODIFIED,
                        "src/App.java",
                        "src/App.java",
                        "class App {}"))));
        when(analyzers.parserVersion(any(), any())).thenReturn("pipeline@2");
        when(analyzers.analyze(any(), any())).thenReturn(FileAnalysisResult.empty());
        RepositoryAnalysisContext persistedContext = new RepositoryAnalysisContext(
                Map.of("messaging.topic", "orders.persisted"), Map.of(), Map.of());
        when(analysisContexts.loadAnalysisContext(eq(job.repositoryId()), any())).thenReturn(persistedContext);
        when(files.findCurrent(job.repositoryId(), "src/App.java"))
                .thenReturn(Optional.of(new IndexingFileStore.CurrentFile(
                        UUID.randomUUID(),
                        AnalyzerPipeline.sha256("class App {}"),
                        "pipeline@1;technology=unsupported;context=" + contextSignature())));

        worker.runOne();

        verify(analyzers).analyze(any(), eq(persistedContext));
        verify(stage).tryReplace(eq(job.id()), eq(job.claimToken()), eq("src/App.java"),
                argThat(json -> mapper.readValue(json, StagedReplacement.class).parserVersion()
                        .equals("pipeline@2;technology=unsupported;context=" + contextSignature())));
    }

    @Test
    void legacyRecoveryReanalyzesEvenAnUnchangedFile() {
        IndexingJob job = job(IndexingJobType.FULL, UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), null, AFTER, "LEGACY_REINDEX_REQUIRED");
        stubFullIndexOf(job, Map.of("src/Same.java", "class Same {}"));
        when(files.findCurrent(job.repositoryId(), "src/Same.java"))
                .thenReturn(Optional.of(new IndexingFileStore.CurrentFile(
                        UUID.randomUUID(), AnalyzerPipeline.sha256("class Same {}"),
                        "pipeline@1;technology=unsupported;context=" + contextSignature())));
        when(analyzers.parserVersion(any(), any())).thenReturn("pipeline@1");
        when(analyzers.analyze(any(), any())).thenReturn(FileAnalysisResult.empty());

        worker.runOne();

        verify(analyzers).analyze(any(), any());
        verify(lifecycle).analysisCompleted(job, new IndexingProgress(1, 1, 0, 0, 0, 0, 1, 1));
    }

    @Test
    void fullReindexUsesThePinnedSnapshotAndReconcilesDrift() {
        IndexingJob job = job(IndexingJobType.FULL);
        when(lifecycle.claimNext()).thenReturn(Optional.of(job));
        when(snapshots.load(job.repository(), AFTER)).thenReturn(snapshot(Map.of(
                "src/Same.java", "class Same {}",
                "src/New.java", "class New {}")));
        when(files.findActivePaths(job.repositoryId()))
                .thenReturn(List.of("src/Same.java", "src/Drift.java"));
        when(files.findCurrent(eq(job.repositoryId()), anyString())).thenReturn(Optional.empty());
        when(files.findCurrent(job.repositoryId(), "src/Same.java"))
                .thenReturn(Optional.of(new IndexingFileStore.CurrentFile(
                        UUID.randomUUID(),
                        AnalyzerPipeline.sha256("class Same {}"),
                        "pipeline@1;technology=unsupported;context=" + contextSignature())));
        when(analyzers.parserVersion(any(), any())).thenReturn("pipeline@1");
        when(analyzers.analyze(any(), any())).thenReturn(FileAnalysisResult.empty());

        worker.runOne();

        verify(changes, never()).load(any());
        verify(analyzers, org.mockito.Mockito.times(1)).analyze(any(), any());
        verify(stage).tryDelete(job.id(), job.claimToken(), "src/Drift.java");
        ArgumentCaptor<IndexingProgress> progress = ArgumentCaptor.forClass(IndexingProgress.class);
        verify(lifecycle).analysisCompleted(eq(job), progress.capture());
        assertThat(progress.getValue()).isEqualTo(new IndexingProgress(3, 1, 1, 1, 0));
    }

    @Test
    void throttlesTheProgressHeartbeatAndLeavesTheFinalCountersToTheTerminalTransition() {
        IndexingJob job = job(IndexingJobType.FULL);
        when(lifecycle.claimNext()).thenReturn(Optional.of(job));
        when(snapshots.load(job.repository(), AFTER)).thenReturn(snapshot(Map.of(
                "src/One.java", "class One {}",
                "src/Two.java", "class Two {}",
                "src/Three.java", "class Three {}")));
        when(files.findActivePaths(job.repositoryId())).thenReturn(List.of());
        when(files.findCurrent(eq(job.repositoryId()), anyString())).thenReturn(Optional.empty());
        when(analyzers.parserVersion(any(), any())).thenReturn("pipeline@1");
        when(analyzers.analyze(any(), any())).thenReturn(FileAnalysisResult.empty());

        assertThat(worker.runOne()).isTrue();

        // The clock never leaves the throttling window, so the only heartbeat is the one that
        // publishes the discovered file count; the per-file counters stay in memory. This
        // repository has no context files, so the context pass announces nothing either.
        verify(jobs, org.mockito.Mockito.times(1))
                .heartbeat(job.id(), job.claimToken(), IndexingProgress.started(3), NOW);
        verify(lifecycle).analysisCompleted(job, new IndexingProgress(3, 3, 0, 0, 0));
    }

    @Test
    void heartbeatsWhileTheContextPassReadsSoASlowRepositoryIsNotTakenForStale() {
        IndexingJob job = job(IndexingJobType.FULL);
        AdvancingClock clock = new AdvancingClock();
        when(lifecycle.claimNext()).thenReturn(Optional.of(job));
        when(snapshots.load(job.repository(), AFTER)).thenReturn(SourceRepositorySnapshot.streamed(
                new SourceCommit(AFTER, NOW, NOW),
                List.of("one.build", "two.build"),
                path -> {
                    clock.advance(Duration.ofSeconds(45));
                    return "plugin " + path;
                }));
        when(analyzers.contextCollector()).thenReturn(acceptingCollector(path -> true));
        when(files.findActivePaths(job.repositoryId())).thenReturn(List.of());
        when(files.findCurrent(eq(job.repositoryId()), anyString())).thenReturn(Optional.empty());
        when(analyzers.parserVersion(any(), any())).thenReturn("pipeline@1");
        when(analyzers.analyze(any(), any())).thenReturn(FileAnalysisResult.empty());
        worker = worker(
                DataSize.ofMegabytes(16),
                IndexingProperties.Exclusions.none(),
                IndexingProperties.FileFailureTolerance.none(),
                clock);

        assertThat(worker.runOne()).isTrue();

        // The context pass moves no counter, so the counters alone cannot tell a job reading a
        // large repository from one that died: a heartbeat has to be written while it reads, or
        // the claim query hands the branch to a second worker.
        ArgumentCaptor<Instant> beats = ArgumentCaptor.forClass(Instant.class);
        ArgumentCaptor<IndexingProgress> reported = ArgumentCaptor.forClass(IndexingProgress.class);
        verify(jobs, atLeastOnce())
                .heartbeat(eq(job.id()), eq(job.claimToken()), reported.capture(), beats.capture());
        assertThat(beats.getAllValues()).anyMatch(beat -> beat.isAfter(NOW));
        // The heartbeat also carries how far the context pass has come, so the pass is visible as
        // work in progress rather than as a run sitting at zero.
        assertThat(reported.getAllValues())
                .anyMatch(beat -> beat.contextTotalFiles() == 2 && beat.contextReadFiles() > 0);
    }

    @Test
    void streamsTheFullSnapshotAndReadsEachFileOnceWhileTheContextCacheHolds() {
        IndexingJob job = job(IndexingJobType.FULL);
        stubFullIndexOf(job, Map.of(
                "src/App.java", "class App {}",
                "docs/guide.md", "# fixture"));

        assertThat(worker.runOne()).isTrue();

        // The context pass reads only what an analyzer asked for and hands the file to the
        // analysis pass, so nothing is fetched twice and no file outlives its own iteration.
        assertThat(reads).containsExactlyInAnyOrderEntriesOf(Map.of(
                "src/App.java", 1,
                "docs/guide.md", 1));
    }

    @Test
    void rereadsContextFilesWhenNothingMayBeHeldBetweenTheTwoStreamedPasses() {
        IndexingJob job = job(IndexingJobType.FULL);
        stubFullIndexOf(job, Map.of(
                "src/App.java", "class App {}",
                "docs/guide.md", "# fixture"));
        worker = worker(DataSize.ofBytes(0));

        assertThat(worker.runOne()).isTrue();

        // A repository too large for the cache stays correct: only the files the context pass
        // needed are read again, and the analysis pass still sees every file exactly once.
        assertThat(reads).containsExactlyInAnyOrderEntriesOf(Map.of(
                "src/App.java", 2,
                "docs/guide.md", 1));
        verify(analyzers, org.mockito.Mockito.times(2)).analyze(any(), any());
    }

    @Test
    void prefetchesAFullSnapshotConcurrentlyWithinTheBoundedWindow() {
        IndexingJob job = job(IndexingJobType.FULL);
        CyclicBarrier concurrentReads = new CyclicBarrier(2);
        when(lifecycle.claimNext()).thenReturn(Optional.of(job));
        when(snapshots.load(job.repository(), AFTER)).thenReturn(SourceRepositorySnapshot.streamed(
                new SourceCommit(AFTER, NOW, NOW),
                List.of("src/One.java", "src/Two.java"),
                path -> {
                    awaitConcurrentRead(concurrentReads);
                    return "class " + (path.contains("One") ? "One" : "Two") + " {}";
                }));
        when(files.findActivePaths(job.repositoryId())).thenReturn(List.of());
        when(files.findCurrent(eq(job.repositoryId()), anyString())).thenReturn(Optional.empty());
        when(analyzers.parserVersion(any(), any())).thenReturn("pipeline@1");
        when(analyzers.analyze(any(), any())).thenReturn(FileAnalysisResult.empty());

        assertThat(worker.runOne()).isTrue();

        verify(lifecycle).analysisCompleted(job, new IndexingProgress(2, 2, 0, 0, 0));
    }

    private void stubFullIndexOf(IndexingJob job, Map<String, String> snapshotFiles) {
        when(lifecycle.claimNext()).thenReturn(Optional.of(job));
        when(snapshots.load(job.repository(), AFTER)).thenReturn(snapshot(snapshotFiles));
        when(files.findActivePaths(job.repositoryId())).thenReturn(List.of());
        when(files.findCurrent(eq(job.repositoryId()), anyString())).thenReturn(Optional.empty());
        when(analyzers.parserVersion(any(), any())).thenReturn("pipeline@1");
        when(analyzers.analyze(any(), any())).thenReturn(FileAnalysisResult.empty());
        when(analyzers.contextCollector())
                .thenReturn(acceptingCollector(path -> path.endsWith(".java")));
    }

    @Test
    void stopsARunAnOperatorCancelledInsteadOfIndexingTheRestOfTheRepository() {
        IndexingJob job = job(IndexingJobType.FULL);
        stubFullIndexOf(job, Map.of(
                "src/One.java", "class One {}",
                "src/Two.java", "class Two {}",
                "src/Three.java", "class Three {}"));
        when(jobs.heartbeat(eq(job.id()), eq(job.claimToken()), any(), any())).thenReturn(true);

        assertThat(worker.runOne()).isTrue();

        // The cancellation is read from the heartbeat that publishes the discovered file count,
        // so the run ends before it analyzes anything.
        verify(lifecycle).cancelled(job, IndexingProgress.started(3));
        verify(lifecycle, never()).analysisCompleted(any(), any());
        verify(lifecycle, never()).failed(any(), any(), any());
        verify(analyzers, never()).analyze(any(), any());
    }

    @Test
    void doesNotCountACancellationAsTheFailureOfTheFileItSurfacedOn() {
        IndexingJob job = job(IndexingJobType.FULL);
        AdvancingClock clock = new AdvancingClock();
        when(lifecycle.claimNext()).thenReturn(Optional.of(job));
        when(snapshots.load(job.repository(), AFTER)).thenReturn(SourceRepositorySnapshot.streamed(
                new SourceCommit(AFTER, NOW, NOW),
                List.of("src/One.java", "src/Two.java", "src/Three.java"),
                path -> {
                    clock.advance(Duration.ofSeconds(45));
                    return "class " + path + " {}";
                }));
        when(files.findActivePaths(job.repositoryId())).thenReturn(List.of());
        when(files.findCurrent(eq(job.repositoryId()), anyString())).thenReturn(Optional.empty());
        when(analyzers.parserVersion(any(), any())).thenReturn("pipeline@1");
        when(analyzers.analyze(any(), any())).thenReturn(FileAnalysisResult.empty());
        when(jobs.heartbeat(eq(job.id()), eq(job.claimToken()), any(), any())).thenReturn(false, true);
        worker = worker(
                DataSize.ofMegabytes(16),
                IndexingProperties.Exclusions.none(),
                IndexingProperties.FileFailureTolerance.none(),
                clock);

        assertThat(worker.runOne()).isTrue();

        // The stop reaches the analysis pass through the same per-file catch as a parser error.
        // Counting it there would blame a file that indexed correctly and, on a repository with a
        // strict failure tolerance, turn a cancellation into a failed run.
        ArgumentCaptor<IndexingProgress> cancelled = ArgumentCaptor.forClass(IndexingProgress.class);
        verify(lifecycle).cancelled(eq(job), cancelled.capture());
        assertThat(cancelled.getValue().failedFiles()).isZero();
        verify(lifecycle, never()).failed(any(), any(), any());
        verify(lifecycle, never()).analysisCompleted(any(), any());
    }

    @Test
    void keepsExcludedPathsOutOfTheIndexWithoutEverReadingThem() {
        IndexingJob job = job(IndexingJobType.FULL);
        when(lifecycle.claimNext()).thenReturn(Optional.of(job));
        when(snapshots.load(job.repository(), AFTER)).thenReturn(snapshot(Map.of(
                "src/App.java", "class App {}",
                "web/node_modules/left-pad/index.js", "module.exports = 0;",
                "web/dist/app.bundle.js", "!function(){}();",
                "web/package-lock.json", "{}",
                "docs/logo.SVG", "<svg/>")));
        // A path excluded today may still be indexed from an earlier configuration.
        when(files.findActivePaths(job.repositoryId()))
                .thenReturn(List.of("src/App.java", "web/package-lock.json"));
        when(files.findCurrent(eq(job.repositoryId()), anyString())).thenReturn(Optional.empty());
        when(analyzers.parserVersion(any(), any())).thenReturn("pipeline@1");
        when(analyzers.analyze(any(), any())).thenReturn(FileAnalysisResult.empty());
        worker = worker(
                DataSize.ofMegabytes(16),
                new IndexingProperties.Exclusions(
                        List.of("**/node_modules/**", "**/dist/**", "**/package-lock.json"),
                        List.of("svg"),
                        DataSize.ofKilobytes(512)),
                IndexingProperties.FileFailureTolerance.none());

        assertThat(worker.runOne()).isTrue();

        // An excluded file is never downloaded, so it costs neither a provider read nor an
        // embedding, and what an earlier run had indexed is reconciled away as drift.
        assertThat(reads).containsOnlyKeys("src/App.java");
        verify(analyzers, times(1)).analyze(any(), any());
        verify(stage).tryDelete(job.id(), job.claimToken(), "web/package-lock.json");
        // Four of the five paths never reach the index, and the job says so: without that count
        // an index this much smaller than its repository has nothing to explain it.
        verify(lifecycle).analysisCompleted(job, new IndexingProgress(2, 1, 0, 1, 0, 4, 0, 0));
    }

    @Test
    void skipsOversizedFilesAndRemovesWhatAnEarlierRunIndexedOfThem() {
        IndexingJob job = job(IndexingJobType.FULL);
        when(lifecycle.claimNext()).thenReturn(Optional.of(job));
        when(snapshots.load(job.repository(), AFTER)).thenReturn(snapshot(Map.of(
                "src/App.java", "class App {}",
                "src/Generated.java", "// generated\n".repeat(200))));
        when(files.findActivePaths(job.repositoryId())).thenReturn(List.of());
        when(files.findCurrent(eq(job.repositoryId()), anyString())).thenReturn(Optional.empty());
        when(analyzers.parserVersion(any(), any())).thenReturn("pipeline@1");
        when(analyzers.analyze(any(), any())).thenReturn(FileAnalysisResult.empty());
        worker = worker(
                DataSize.ofMegabytes(16),
                new IndexingProperties.Exclusions(List.of(), List.of(), DataSize.ofBytes(100)),
                IndexingProperties.FileFailureTolerance.none());

        assertThat(worker.runOne()).isTrue();

        // The size rule needs the file, so the read still happens; the analysis and the embedding
        // it would have produced do not.
        verify(analyzers, times(1)).analyze(any(), any());
        verify(stage).tryDelete(job.id(), job.claimToken(), "src/Generated.java");
        verify(lifecycle).analysisCompleted(job, new IndexingProgress(2, 1, 0, 1, 0, 1, 0, 0));
    }

    @Test
    void forcedRefreshCannotPublishOldFactsWhenOneFileFailsWithinNormalTolerance() {
        IndexingJob job = job(IndexingJobType.FULL, UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), null, AFTER, "LEGACY_REINDEX_REQUIRED");
        stubFullIndexOf(job, Map.of("src/Same.java", "class Same {}"));
        when(files.findCurrent(job.repositoryId(), "src/Same.java"))
                .thenReturn(Optional.of(new IndexingFileStore.CurrentFile(
                        UUID.randomUUID(), AnalyzerPipeline.sha256("class Same {}"),
                        "pipeline@1;technology=unsupported;context=" + contextSignature())));
        when(analyzers.analyze(any(), any())).thenThrow(new IllegalStateException("unparseable file"));
        worker = worker(DataSize.ofMegabytes(16), IndexingProperties.Exclusions.none(),
                new IndexingProperties.FileFailureTolerance(5, 0.1));

        assertThat(worker.runOne()).isTrue();

        verify(lifecycle).failed(eq(job), argThat(progress -> progress.failedFiles() == 1),
                argThat(failure -> failure.summary().equals("INDEXING_FILE_FAILURE_LIMIT")));
        verify(lifecycle, never()).analysisCompleted(any(), any());
    }

    @Test
    void collectsDiagnosticsWithinToleranceButRejectsIncompleteAnalysis() {
        IndexingJob job = job(IndexingJobType.FULL);
        when(lifecycle.claimNext()).thenReturn(Optional.of(job));
        when(snapshots.load(job.repository(), AFTER)).thenReturn(snapshot(Map.of(
                "src/One.java", "class One {}",
                "src/Unparseable.java", "class Unparseable {",
                "src/Three.java", "class Three {}")));
        when(files.findActivePaths(job.repositoryId())).thenReturn(List.of());
        when(files.findCurrent(eq(job.repositoryId()), anyString())).thenReturn(Optional.empty());
        when(analyzers.parserVersion(any(), any())).thenReturn("pipeline@1");
        when(analyzers.analyze(any(), any())).thenAnswer(invocation -> {
            IndexingFileInput file = invocation.getArgument(0);
            if (file.path().equals("src/Unparseable.java")) {
                throw new IllegalStateException("unbalanced braces in " + file.path());
            }
            return FileAnalysisResult.empty();
        });
        worker = worker(
                DataSize.ofMegabytes(16),
                IndexingProperties.Exclusions.none(),
                new IndexingProperties.FileFailureTolerance(5, 0.1));

        assertThat(worker.runOne()).isTrue();

        verify(lifecycle).failed(eq(job), eq(new IndexingProgress(3, 2, 0, 0, 1)), any());
        verify(lifecycle, never()).analysisCompleted(any(), any());
        verify(lifecycle, never()).retryable(any(), any(), any(), any());
    }

    @Test
    void givesUpWhenPermanentFileFailuresPassTheConfiguredTolerance() {
        IndexingJob job = job(IndexingJobType.FULL);
        when(lifecycle.claimNext()).thenReturn(Optional.of(job));
        when(snapshots.load(job.repository(), AFTER)).thenReturn(snapshot(Map.of(
                "src/One.java", "class One {}",
                "src/Two.java", "class Two {}",
                "src/Three.java", "class Three {}",
                "src/Four.java", "class Four {}")));
        when(files.findActivePaths(job.repositoryId())).thenReturn(List.of());
        when(files.findCurrent(eq(job.repositoryId()), anyString())).thenReturn(Optional.empty());
        when(analyzers.parserVersion(any(), any())).thenReturn("pipeline@1");
        when(analyzers.analyze(any(), any()))
                .thenThrow(new IllegalStateException("analyzer is broken, token=fixture-secret"));
        worker = worker(
                DataSize.ofMegabytes(16),
                IndexingProperties.Exclusions.none(),
                new IndexingProperties.FileFailureTolerance(1, 0.25));

        assertThat(worker.runOne()).isTrue();

        // A repository failing wholesale is not worth finishing, and retrying deterministic
        // analyzer failures would only repeat them, so the job fails without another attempt.
        ArgumentCaptor<IndexingFailure> failed = ArgumentCaptor.forClass(IndexingFailure.class);
        ArgumentCaptor<IndexingProgress> progress = ArgumentCaptor.forClass(IndexingProgress.class);
        verify(lifecycle).failed(eq(job), progress.capture(), failed.capture());
        assertThat(progress.getValue().failedFiles()).isEqualTo(2);
        assertThat(failed.getValue().summary()).isEqualTo("INDEXING_FILE_FAILURE_LIMIT");
        assertThat(failed.getValue().detail())
                .contains("token=***")
                .doesNotContain("fixture-secret");
        verify(lifecycle, never()).retryable(any(), any(), any(), any());
    }

    @Test
    void retriesTheWholeJobWhenASingleFileFailsForAReasonThatIsNotTheFile() {
        IndexingJob job = job(IndexingJobType.FULL);
        when(lifecycle.claimNext()).thenReturn(Optional.of(job));
        when(snapshots.load(job.repository(), AFTER)).thenReturn(snapshot(Map.of(
                "src/One.java", "class One {}",
                "src/Two.java", "class Two {}")));
        when(files.findActivePaths(job.repositoryId())).thenReturn(List.of());
        when(files.findCurrent(eq(job.repositoryId()), anyString())).thenReturn(Optional.empty());
        when(analyzers.parserVersion(any(), any())).thenReturn("pipeline@1");
        when(analyzers.analyze(any(), any()))
                .thenThrow(new TransientDataAccessResourceException("connection reset"));
        worker = worker(
                DataSize.ofMegabytes(16),
                IndexingProperties.Exclusions.none(),
                new IndexingProperties.FileFailureTolerance(100, 1.0));

        assertThat(worker.runOne()).isTrue();

        // Tolerating file failures must not swallow an infrastructure failure: the run is
        // abandoned on the first one so the retry sees the whole repository again.
        verify(lifecycle).retryable(
                eq(job), eq(new IndexingProgress(2, 0, 0, 0, 1)), eq(NOW.plusSeconds(30)), any());
        verify(analyzers, times(1)).analyze(any(), any());
    }

    @Test
    void dropsAnIncrementalChangeToAnExcludedPath() {
        IndexingJob job = job(IndexingJobType.INCREMENTAL);
        when(lifecycle.claimNext()).thenReturn(Optional.of(job));
        when(changes.load(any())).thenReturn(new SourceChangeSet(
                event(job),
                new SourceCommit(AFTER, NOW, NOW),
                List.of(
                        changed(SourceChangeType.MODIFIED, "src/App.java", "src/App.java", "class App {}"),
                        changed(
                                SourceChangeType.MODIFIED,
                                "web/package-lock.json",
                                "web/package-lock.json",
                                "{\"lockfileVersion\":3}"))));
        when(files.findCurrent(eq(job.repositoryId()), anyString())).thenReturn(Optional.empty());
        when(analyzers.parserVersion(any(), any())).thenReturn("pipeline@1");
        when(analyzers.analyze(any(), any())).thenReturn(FileAnalysisResult.empty());
        worker = worker(
                DataSize.ofMegabytes(16),
                new IndexingProperties.Exclusions(
                        List.of("**/package-lock.json"), List.of(), DataSize.ofKilobytes(512)),
                IndexingProperties.FileFailureTolerance.none());

        assertThat(worker.runOne()).isTrue();

        verify(analyzers, times(1)).analyze(any(), any());
        verify(stage, never()).tryReplace(any(), any(), eq("web/package-lock.json"), anyString());
        verify(stage).tryDelete(job.id(), job.claimToken(), "web/package-lock.json");
        verify(lifecycle).analysisCompleted(job, new IndexingProgress(2, 1, 0, 1, 0, 1, 0, 0));
    }

    @Test
    void admissionDelayIsRefundedEvenOnTheLastAttempt() {
        var job = org.mockito.Mockito.spy(job(IndexingJobType.INCREMENTAL));
        org.mockito.Mockito.doReturn(100).when(job).attemptCount();
        when(lifecycle.claimNext()).thenReturn(Optional.of(job));
        when(changes.load(any())).thenThrow(new SourceClientException(
                SourceFailureType.ADMISSION_DELAY, "deferred", Duration.ofSeconds(90), null));

        worker.runOne();

        verify(lifecycle).retryable(job, IndexingProgress.started(0), NOW.plusSeconds(90),
                IndexingFailure.deferred("SOURCE_ADMISSION_DELAY"));
    }

    @Test
    void classifiesRetryableAndPermanentSourceFailuresAndRedactsProviderCredentials() {
        IndexingJob retryableJob = job(IndexingJobType.INCREMENTAL);
        when(lifecycle.claimNext()).thenReturn(Optional.of(retryableJob));
        when(changes.load(any())).thenThrow(new SourceClientException(
                SourceFailureType.RATE_LIMITED,
                "compare rejected for https://oauth2:glpat-fixture-secret@gitlab.example.com/team",
                Duration.ofSeconds(7),
                null));

        worker.runOne();

        ArgumentCaptor<IndexingFailure> retried = ArgumentCaptor.forClass(IndexingFailure.class);
        verify(lifecycle).retryable(
                eq(retryableJob),
                eq(IndexingProgress.started(0)),
                eq(NOW.plusSeconds(30)),
                retried.capture());
        assertThat(retried.getValue().summary()).isEqualTo("SOURCE_RATE_LIMITED");
        assertThat(retried.getValue().detail())
                .startsWith("SourceClientException: compare rejected for https://***@gitlab.example.com/team")
                .doesNotContain("glpat-fixture-secret");

        IndexingJob failedJob = job(IndexingJobType.INCREMENTAL);
        when(lifecycle.claimNext()).thenReturn(Optional.of(failedJob));
        reset(changes);
        org.mockito.Mockito.doThrow(new SourceClientException(
                SourceFailureType.FILE_NOT_FOUND,
                "file vanished, private_token=fixture-secret")).when(changes).load(any());

        worker.runOne();

        ArgumentCaptor<IndexingFailure> failed = ArgumentCaptor.forClass(IndexingFailure.class);
        verify(lifecycle).failed(
                eq(failedJob), eq(IndexingProgress.started(0)), failed.capture());
        assertThat(failed.getValue().summary()).isEqualTo("SOURCE_FILE_NOT_FOUND");
        assertThat(failed.getValue().detail())
                .contains("file vanished, private_token=***")
                .doesNotContain("fixture-secret");
    }

    @Test
    void retriesTransientDatabaseFailuresAndRedactsConnectionCredentials() {
        IndexingJob job = job(IndexingJobType.INCREMENTAL);
        when(lifecycle.claimNext()).thenReturn(Optional.of(job));
        when(changes.load(any())).thenReturn(new SourceChangeSet(
                event(job),
                new SourceCommit(AFTER, NOW, NOW),
                List.of(changed(
                        SourceChangeType.MODIFIED,
                        "src/App.java",
                        "src/App.java",
                        "class App {}"))));
        when(analyzers.parserVersion(any(), any())).thenReturn("pipeline@1");
        when(analyzers.analyze(any(), any())).thenReturn(FileAnalysisResult.empty());
        when(files.findCurrent(job.repositoryId(), "src/App.java")).thenReturn(Optional.empty());
        org.mockito.Mockito.doThrow(new TransientDataAccessResourceException(
                        "connection failed, password=fixture-database-password"))
                .when(stage).tryReplace(eq(job.id()), eq(job.claimToken()), eq("src/App.java"), anyString());

        assertThat(worker.runOne()).isTrue();

        ArgumentCaptor<IndexingFailure> retried = ArgumentCaptor.forClass(IndexingFailure.class);
        verify(lifecycle).retryable(
                eq(job),
                eq(new IndexingProgress(1, 0, 0, 0, 1)),
                eq(NOW.plusSeconds(30)),
                retried.capture());
        verify(files, never()).removeUnsupportedFacts(job.serviceId());
        assertThat(retried.getValue().summary()).isEqualTo("RETRYABLE_DATABASE_FAILURE");
        assertThat(retried.getValue().detail())
                .contains("TransientDataAccessResourceException")
                .contains("connection failed, password=***")
                .doesNotContain("fixture-database-password");
        verify(lifecycle, never()).failed(any(), any(), any());
    }

    /** Snapshot that serves a file only when it is asked for, counting the provider reads. */
    private SourceRepositorySnapshot snapshot(Map<String, String> files) {
        return SourceRepositorySnapshot.streamed(
                new SourceCommit(AFTER, NOW, NOW),
                List.copyOf(files.keySet()),
                path -> {
                    reads.merge(path, 1, Integer::sum);
                    return files.get(path);
                });
    }

    private static RepositoryContextCollector acceptingCollector(
            java.util.function.Predicate<String> accepted) {
        return new RepositoryContextCollector() {

            @Override
            public boolean supportsIncremental() {
                return true;
            }

            @Override
            public boolean accepts(String path) {
                return accepted.test(path);
            }

            @Override
            public void add(IndexingFileInput file) {
                // The streamed pass is asserted through the snapshot read counters.
            }

            @Override
            public RepositoryAnalysisContext build() {
                return RepositoryAnalysisContext.empty();
            }
        };
    }

    /** A clock the snapshot fixtures move forward, so a slow provider read can be expressed. */
    private static final class AdvancingClock extends Clock {

        private final AtomicReference<Instant> now = new AtomicReference<>(NOW);

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now.get();
        }

        void advance(Duration elapsed) {
            now.updateAndGet(instant -> instant.plus(elapsed));
        }
    }

    private static void awaitConcurrentRead(CyclicBarrier concurrentReads) {
        try {
            concurrentReads.await(2, TimeUnit.SECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new RetryableIndexingException("test snapshot read was interrupted", exception);
        } catch (BrokenBarrierException | TimeoutException exception) {
            throw new IllegalStateException("snapshot reads were not concurrent", exception);
        }
    }

    private static SourceChangedFileContent changed(
            SourceChangeType type,
            String oldPath,
            String newPath,
            String content) {
        return new SourceChangedFileContent(new SourceFileChange(type, oldPath, newPath), content);
    }

    private static SourceChangeEvent event(IndexingJob job) {
        return new SourceChangeEvent(
                job.serviceId(),
                job.repository(),
                job.branch(),
                job.beforeCommitSha(),
                job.targetCommitSha(),
                SourceChangeEvent.identity(job.repository(), job.branch(), job.targetCommitSha()),
                new kz.kazdream.archmind.source.domain.SourceDeliveryContext(null, null),
                job.createdAt());
    }

    private static IndexingJob job(IndexingJobType type) {
        return job(type, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                type == IndexingJobType.INCREMENTAL ? BEFORE : null, AFTER);
    }

    private static IndexingJob job(IndexingJobType type, UUID serviceId, UUID repositoryId,
                                   UUID branchId, String before, String after) {
        return job(type, serviceId, repositoryId, branchId, before, after, null);
    }

    private static IndexingJob job(IndexingJobType type, UUID serviceId, UUID repositoryId,
                                   UUID branchId, String before, String after, String failure) {
        return new IndexingJob(
                UUID.randomUUID(),
                UUID.randomUUID(),
                serviceId,
                repositoryId,
                branchId,
                SourceProvider.GITLAB,
                101,
                "https://gitlab.example.com/team/orders.git",
                "main",
                after,
                before,
                IndexingJob.idempotencyKey(repositoryId, branchId, after),
                type,
                type == IndexingJobType.FULL ? IndexingTrigger.MANUAL : IndexingTrigger.WEBHOOK,
                IndexingJobStatus.RUNNING,
                1,
                0,
                0,
                0,
                0,
                0,
                0,
                0,
                0,
                NOW.minusSeconds(10),
                NOW.minusSeconds(5),
                null,
                NOW.minusSeconds(5),
                NOW.minusSeconds(5),
                NOW.minusSeconds(10),
                null,
                failure,
                null, UUID.randomUUID());
    }
}
