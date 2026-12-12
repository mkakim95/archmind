package kz.kazdream.archmind.indexing.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import kz.kazdream.archmind.indexing.application.port.out.IndexStage;
import kz.kazdream.archmind.indexing.application.port.out.IndexingAnalysisContextStore;
import kz.kazdream.archmind.indexing.application.port.out.IndexingFileStore;
import kz.kazdream.archmind.indexing.application.port.out.IndexingJobRepository;
import kz.kazdream.archmind.indexing.application.port.out.RepositoryContextCollector;
import kz.kazdream.archmind.indexing.application.port.out.SourceScopeClassifier;
import kz.kazdream.archmind.indexing.domain.IndexingFailure;
import kz.kazdream.archmind.indexing.domain.IndexingJob;
import kz.kazdream.archmind.indexing.domain.IndexingJobType;
import kz.kazdream.archmind.indexing.domain.IndexingProgress;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.indexing.domain.technology.FileTechnologyDetection;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext.SnapshotFile;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext;
import kz.kazdream.archmind.indexing.domain.analysis.StagedReplacement;
import kz.kazdream.archmind.indexing.infrastructure.IndexingProperties;
import kz.kazdream.archmind.source.application.port.in.SourceChangeDataPort;
import kz.kazdream.archmind.source.application.port.in.SourceSnapshotDataPort;
import kz.kazdream.archmind.source.application.port.out.SourceClientException;
import kz.kazdream.archmind.source.application.port.out.SourceFailureType;
import kz.kazdream.archmind.source.domain.SourceChangeEvent;
import kz.kazdream.archmind.source.domain.SourceChangeType;
import kz.kazdream.archmind.source.domain.SourceDeliveryContext;
import kz.kazdream.archmind.source.domain.SourceFileChange;
import kz.kazdream.archmind.source.domain.SourceRepositorySnapshot;
import kz.kazdream.archmind.operations.infrastructure.OperationsMetrics;
import kz.kazdream.archmind.operations.infrastructure.OperationsMetrics.Result;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

@Service
public class SingleIndexingWorker {

    private static final Logger LOGGER = LoggerFactory.getLogger(SingleIndexingWorker.class);

    private final IndexingJobLifecycle lifecycle;
    private final IndexingJobRepository jobs;
    private final IndexingFileStore files;
    private final IndexingAnalysisContextStore analysisContexts;
    private final IndexStage stage;
    private final ObjectMapper mapper;
    private final SourceChangeDataPort changes;
    private final SourceSnapshotDataPort snapshots;
    private final AnalyzerPipeline analyzers;
    private final TechnologyDetectionPipeline technologies;
    private final IndexingProperties properties;
    private final IndexingFileFilter fileFilter;
    private final Clock clock;
    private static final String METADATA_VERSION = "deployment-metadata@1";
    private final String metadataSignature;
    private final String contextSignature;
    private final AtomicBoolean executing = new AtomicBoolean();

    @Autowired
    public SingleIndexingWorker(
            IndexingJobLifecycle lifecycle,
            IndexingJobRepository jobs,
            IndexingFileStore files,
            IndexingAnalysisContextStore analysisContexts,
            IndexStage stage,
            ObjectMapper mapper,
            SourceChangeDataPort changes,
            SourceSnapshotDataPort snapshots,
            AnalyzerPipeline analyzers,
            TechnologyDetectionPipeline technologies,
            List<SourceScopeClassifier> classifiers,
            IndexingProperties properties) {
        this(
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
                classifiers,
                properties,
                Clock.systemUTC());
    }

    SingleIndexingWorker(
            IndexingJobLifecycle lifecycle,
            IndexingJobRepository jobs,
            IndexingFileStore files,
            IndexingAnalysisContextStore analysisContexts,
            IndexStage stage,
            ObjectMapper mapper,
            SourceChangeDataPort changes,
            SourceSnapshotDataPort snapshots,
            AnalyzerPipeline analyzers,
            TechnologyDetectionPipeline technologies,
            List<SourceScopeClassifier> classifiers,
            IndexingProperties properties,
            Clock clock) {
        this.lifecycle = lifecycle;
        this.jobs = jobs;
        this.files = files;
        this.analysisContexts = analysisContexts;
        this.stage = stage;
        this.mapper = mapper;
        this.changes = changes;
        this.snapshots = snapshots;
        this.analyzers = analyzers;
        this.technologies = technologies;
        this.properties = properties;
        this.fileFilter = IndexingFileFilter.from(properties.exclusions(), classifiers);
        this.metadataSignature = AnalyzerPipeline.sha256(METADATA_VERSION + ":" + fileFilter.signature());
        this.contextSignature = AnalyzerPipeline.sha256(analyzers.contextSignature() + ":"
                + technologies.contextSignature() + ":" + fileFilter.signature());
        this.clock = clock;
    }

    @Scheduled(
            fixedDelayString = "${archmind.indexing.poll-interval:1s}",
            initialDelayString = "${archmind.indexing.initial-delay:0s}")
    public void poll() {
        runOne();
    }

    public boolean runOne() {
        if (!executing.compareAndSet(false, true)) {
            return false;
        }
        try {
            var claimed = lifecycle.claimNext();
            if (claimed.isEmpty()) {
                return false;
            }
            try {
                execute(claimed.get());
            } catch (IndexingLeaseLostException lost) {
                var job = claimed.get();
                OperationsMetrics.GLOBAL.indexFinished(Result.LEASE_LOST, job.claimAt(), job.createdAt(), clock.instant());
                LOGGER.info("Discarded obsolete indexing attempt job={}", claimed.get().id());
            }
            return true;
        } finally {
            executing.set(false);
        }
    }

    private void execute(IndexingJob job) {
        IndexingProgressTracker progress = new IndexingProgressTracker(
                jobs, job.id(), job.claimToken(), clock, properties.heartbeatInterval());
        LOGGER.info(
                "Indexing job started service={} job={} branch={} commit={} type={} attempt={}",
                job.serviceId(), job.id(), job.branch(), job.targetCommitSha(), job.type(), job.attemptCount());
        try {
            try (var heartbeat = progress.renewDuringAnalysis()) {
                var pipeline = analysisContexts.deploymentOnly(job.repositoryId())
                        ? AnalyzerPipeline.METADATA_ONLY : analyzers;
                boolean reconstruct = job.requiresFullRefresh()
                        || !pipeline.contextCollector().supportsIncremental()
                        || analysisContexts.requiresReconstruction(job.repositoryId(), signature(pipeline));
                if (!reconstruct && job.type() == IndexingJobType.INCREMENTAL) {
                    processIncremental(job, progress, pipeline);
                } else {
                    processFull(job, progress, reconstruct, pipeline);
                }
            }
            progress.checkLease();
            if (progress.current().failedFiles() > 0) {
                throw new IndexingFileFailureLimitException("incomplete analysis of changed files", null);
            }
            lifecycle.analysisCompleted(job, progress.current());
        } catch (IndexingLeaseLostException lost) {
            throw lost;
        } catch (IndexingCancelledException cancelled) {
            lifecycle.cancelled(job, progress.current());
        } catch (RuntimeException failure) {
            handleFailure(job, progress.current(), failure);
        }
    }

    private void stageDelete(IndexingJob job, String path) {
        if (!stage.tryDelete(job.id(), job.claimToken(), path)) {
            throw new IndexingCancelledException("claim no longer accepts staged changes");
        }
    }

    private void processIncremental(IndexingJob job, IndexingProgressTracker progress, AnalyzerPipeline pipeline) {
        var event = new SourceChangeEvent(
                job.serviceId(),
                job.repository(),
                job.branch(),
                job.beforeCommitSha(),
                job.targetCommitSha(),
                SourceChangeEvent.identity(job.repository(), job.branch(), job.targetCommitSha()),
                new SourceDeliveryContext(null, null),
                job.createdAt());
        var changeSet = changes.load(event);
        if (!changeSet.complete()) {
            processFull(job, progress, true, pipeline);
            return;
        }
        jobs.updateCommitMetadata(job.id(), job.claimToken(),
                changeSet.targetCommit().authoredAt(), changeSet.targetCommit().committedAt());

        progress.start(changeSet.changes().size());
        Set<String> affectedPaths = new HashSet<>();
        changeSet.changes().forEach(change -> {
            affectedPaths.add(change.oldPath());
            affectedPaths.add(change.newPath());
        });
        var destinations = changeSet.changes().stream().filter(SourceFileChange::requiresTargetContent)
                .map(SourceFileChange::newPath).toList();
        var changedFiles = new SnapshotFileReader(
                SourceRepositorySnapshot.streamed(changeSet.targetCommit(), destinations, changeSet::content),
                properties.snapshotContentCache().toBytes(), fileFilter::accepts);
        reportUnknownScope(job, changedFiles.paths());
        RepositoryContextCollector collector = pipeline.contextCollector();
        changedFiles.readContextFiles(changedFiles.paths().stream().filter(collector::accepts).toList(),
                properties.snapshotPrefetchWindow(), (path, content) -> {
                    progress.tick();
                    collectContext(job, collector, path, content);
                });
        Set<String> supportingPaths = new HashSet<>();
        SnapshotFileReader companions = null;
        if (affectedPaths.stream().filter(fileFilter::accepts).anyMatch(collector::acceptsCompanion)) {
            supportingPaths.addAll(files.findActiveSnapshotInputs(job.repositoryId()));
            if (!supportingPaths.isEmpty() || collector.hasSnapshotRoots()) {
                companions = new SnapshotFileReader(snapshots.load(job.repository(), job.targetCommitSha()),
                        properties.snapshotContentCache().toBytes(),
                        path -> !affectedPaths.contains(path) && fileFilter.accepts(path)
                                && collector.acceptsCompanion(path));
            }
        }
        if (companions != null) {
            progress.startContext(companions.paths().size());
            companions.readContextFiles(companions.paths(), properties.snapshotPrefetchWindow(), (path, content) -> {
                progress.advanceContext();
                if (fileFilter.acceptsSize(content)) {
                    collector.addCompanion(input(job, path, content));
                }
            });
        }
        RepositoryAnalysisContext context = pipeline.mergeContext(
                analysisContexts.loadAnalysisContext(job.repositoryId(), affectedPaths), collector.build());
        context.snapshotNodesByFile().keySet().forEach(file -> supportingPaths.add(file.path()));
        List<String> toRefresh = companions == null ? List.of()
                : companions.paths().stream().filter(supportingPaths::contains).toList();
        Set<String> companionPaths = Set.copyOf(toRefresh);
        List<String> dependents = analysisContexts.dependents(job.repositoryId(), affectedPaths, context)
                .stream().filter(fileFilter::accepts).filter(path -> !companionPaths.contains(path))
                .sorted().toList();
        int additional = toRefresh.size() + dependents.size();
        if (additional != 0) {
            progress.advance(current -> current.additionalFiles(additional));
        }

        for (var change : changeSet.changes()) {
            try {
                if (change.type() == SourceChangeType.DELETED) {
                    stageDelete(job, change.oldPath());
                    progress.advance(IndexingProgress::deleted);
                } else if (!fileFilter.accepts(change.newPath())) {
                    dropExcluded(job, progress, change.oldPath(), change.newPath());
                } else {
                    String content = changedFiles.content(change.newPath());
                    if (!fileFilter.acceptsSize(content)) {
                        dropExcluded(job, progress, change.oldPath(), change.newPath());
                        continue;
                    }
                    String pathToRemove = change.type() == SourceChangeType.RENAMED
                            ? change.oldPath()
                            : null;
                    boolean changed = processContent(
                            job, input(job, change.newPath(), content), pathToRemove, context, false, pipeline);
                    progress.advance(changed ? IndexingProgress::processed : IndexingProgress::skipped);
                }
            } catch (RuntimeException failure) {
                isolateFileFailure(job, progress, change.newPath(), failure);
            }
        }
        if (companions != null) {
            analyzeSnapshotFiles(job, progress, companions, toRefresh, context, false, pipeline);
        }
        if (!dependents.isEmpty()) {
            var target = new SnapshotFileReader(
                    SourceRepositorySnapshot.streamed(changeSet.targetCommit(), dependents, changeSet::content),
                    0, fileFilter::accepts);
            analyzeSnapshotFiles(job, progress, target, dependents, context, true, pipeline);
        }
    }

    /**
     * Indexes a pinned commit without ever holding the repository in memory. The snapshot is
     * streamed twice: the first pass reads only the files an analyzer can derive repository-wide
     * context from, the second analyzes and stores every indexable file. Both passes use a small,
     * bounded prefetch window, so heap use no longer grows with repository size and provider
     * latency is not serialized with analysis. Excluded paths are dropped from the listing before
     * either pass, so they cost no provider read at all.
     */
    private void processFull(IndexingJob job, IndexingProgressTracker progress, boolean reconstruct, AnalyzerPipeline pipeline) {
        SnapshotFileReader snapshot = new SnapshotFileReader(
                snapshots.load(job.repository(), job.targetCommitSha()),
                properties.snapshotContentCache().toBytes(),
                fileFilter::accepts);
        jobs.updateCommitMetadata(
                job.id(), job.claimToken(), snapshot.targetCommit().authoredAt(), snapshot.targetCommit().committedAt());
        // Excluded paths are dropped from the listing, so anything indexed under an earlier
        // exclusion configuration is reconciled here as drift and removed.
        List<String> paths = snapshot.paths();
        reportUnknownScope(job, paths);
        Set<String> snapshotPaths = new HashSet<>(paths);
        var obsolete = files.findActivePaths(job.repositoryId()).stream()
                .filter(path -> !snapshotPaths.contains(path))
                .toList();
        progress.start(paths.size() + obsolete.size());
        progress.exclude(snapshot.excludedPathCount());
        if (snapshot.excludedPathCount() > 0) {
            LOGGER.info(
                    "Indexing excluded files service={} job={} commit={} indexable={} excluded={}",
                    job.serviceId(), job.id(), job.targetCommitSha(),
                    paths.size(), snapshot.excludedPathCount());
        }

        RepositoryContextCollector collector = pipeline.contextCollector();
        List<String> contextPaths = paths.stream()
                .filter(collector::accepts)
                .toList();
        progress.startContext(contextPaths.size());
        snapshot.readContextFiles(
                contextPaths,
                properties.snapshotPrefetchWindow(),
                (path, content) -> {
                    progress.advanceContext();
                    collectContext(job, collector, path, content);
                });
        RepositoryAnalysisContext context = collector.build();

        analyzeSnapshotFiles(job, progress, snapshot, paths, context, reconstruct, pipeline);
        for (String path : obsolete) {
            try {
                stageDelete(job, path);
                progress.advance(IndexingProgress::deleted);
            } catch (RuntimeException failure) {
                isolateFileFailure(job, progress, path, failure);
            }
        }
    }

    private void reportUnknownScope(IndexingJob job, List<String> paths) {
        long unknown = paths.stream().filter(path -> fileFilter.role(path) == SourceScopeClassifier.SourceRole.UNKNOWN)
                .count();
        if (unknown > 0) {
            LOGGER.info("Indexing includes paths of uncertain source scope service={} job={} unknown={}",
                    job.serviceId(), job.id(), unknown);
        }
    }

    private void analyzeSnapshotFiles(IndexingJob job, IndexingProgressTracker progress,
                                      SnapshotFileReader snapshot, List<String> paths,
                                      RepositoryAnalysisContext context, boolean reconstruct, AnalyzerPipeline pipeline) {
        snapshot.readFiles(paths, properties.snapshotPrefetchWindow(), (path, content) -> {
            try {
                if (!fileFilter.acceptsSize(content)) {
                    dropExcluded(job, progress, path, path);
                    return;
                }
                boolean changed = processContent(job, input(job, path, content), null, context, reconstruct, pipeline);
                progress.advance(changed ? IndexingProgress::processed : IndexingProgress::skipped);
            } catch (RuntimeException failure) {
                isolateFileFailure(job, progress, path, failure);
            }
        });
    }

    private void collectContext(
            IndexingJob job, RepositoryContextCollector collector, String path, String content) {
        if (fileFilter.acceptsSize(content)) {
            collector.add(input(job, path, content));
        }
    }

    /**
     * Removes an excluded file from the index and records the outcome.
     *
     * <p>A file excluded by size passed the path rules, and an excluded file reached by an
     * incremental change was never in the snapshot reconciliation, so neither is covered by drift
     * removal. Deleting the path keeps chunks written under an earlier configuration from lingering
     * in the index.
     */
    private void dropExcluded(
            IndexingJob job, IndexingProgressTracker progress, String oldPath, String newPath) {
        stageDelete(job, newPath);
        if (!oldPath.equals(newPath)) {
            stageDelete(job, oldPath);
        }
        progress.exclude(1);
        progress.advance(IndexingProgress::deleted);
    }

    /** Tolerance controls how many diagnostics we collect before aborting. No partial run publishes. */
    private void isolateFileFailure(
            IndexingJob job, IndexingProgressTracker progress, String path, RuntimeException failure) {
        // A cancellation reaches this method through the same per-file catch as a parser error, but
        // no file is at fault and the run is over: it has to pass through untouched.
        if (failure instanceof IndexingCancelledException || failure instanceof IndexingLeaseLostException) {
            throw failure;
        }
        progress.advance(IndexingProgress::failed);
        if (retryable(failure)) {
            throw failure;
        }
        IndexingProgress current = progress.current();
        LOGGER.warn(
                "Indexing file failed service={} job={} path={} failed={} total={} failure={} detail={}",
                job.serviceId(), job.id(), path, current.failedFiles(), current.totalFiles(),
                sanitizedSummary(failure), detail(failure));
        // A failed replacement can leave the old facts active. A quarantined snapshot cannot
        // be published until every file in it has been successfully refreshed or removed.
        if (job.requiresFullRefresh()
                || properties.fileFailureTolerance().exceeded(current.failedFiles(), current.totalFiles())) {
            throw new IndexingFileFailureLimitException(
                    "indexing gave up after " + current.failedFiles() + " of " + current.totalFiles()
                            + " files failed, most recently " + path,
                    failure);
        }
    }

    private String detail(RuntimeException failure) {
        return IndexingFailure.of(sanitizedSummary(failure), failure, properties.recordFailureDetail())
                .detail();
    }

    private boolean processContent(
            IndexingJob job,
            IndexingFileInput input,
            String pathToRemove,
            RepositoryAnalysisContext context, boolean reconstruct, AnalyzerPipeline pipeline) {
        String parserVersion = pipeline == AnalyzerPipeline.METADATA_ONLY ? METADATA_VERSION
                : combinedParserVersion(input, context);
        var current = files.findCurrent(job.repositoryId(), input.path()).orElse(null);
        // A rename source may itself be another rename's destination. Always stage destinations
        // in this case, even when their content is identical to the current file.
        if (pathToRemove != null && !pathToRemove.equals(input.path())) {
            stageDelete(job, pathToRemove);
        } else if (current != null
                && !reconstruct
                && current.contentHash().equals(input.contentHash())
                && parserVersion.equals(current.parserVersion())) {
            return false;
        }
        var payload = StagedReplacement.of(input, parserVersion, pipeline.analyze(input, context),
                pipeline == AnalyzerPipeline.METADATA_ONLY ? FileTechnologyDetection.empty(input.path()) : technologies.detect(input),
                signature(pipeline));
        if (!stage.tryReplace(job.id(), job.claimToken(), input.path(), mapper.writeValueAsString(payload))) {
            throw new IndexingCancelledException("claim no longer accepts staged changes");
        }
        return true;
    }

    private String signature(AnalyzerPipeline pipeline) {
        return pipeline == AnalyzerPipeline.METADATA_ONLY ? metadataSignature : contextSignature;
    }

    private String combinedParserVersion(IndexingFileInput input, RepositoryAnalysisContext context) {
        String analysisVersion = analyzers.parserVersion(input, context);
        String technologyVersion = technologies.detectorVersion(input);
        String combined = analysisVersion + ";technology=" + technologyVersion + ";context=" + contextSignature;
        var snapshotNodes = context.snapshotNodesByFile().get(SnapshotFile.of(input));
        if (snapshotNodes != null) {
            // All files supporting a joint claim must move to the same commit, including files
            // whose own content is unchanged. A zero-fact root retains a marker for dependency recovery.
            StringBuilder signature = new StringBuilder(combined).append('@').append(input.commitSha());
            snapshotNodes.forEach(node -> signature.append('|').append(node.evidence().analyzerVersion())
                    .append('|').append(node.evidence().fingerprint()).append('|').append(node.attributesJson()));
            return IndexingFileStore.SNAPSHOT_VERSION_PREFIX + AnalyzerPipeline.sha256(signature.toString());
        }
        return combined.length() <= 120 ? combined
                : AnalyzerPipeline.compactVersion(combined, analyzers.knownWithoutArchitectureFacts(analysisVersion));
    }

    private static IndexingFileInput input(IndexingJob job, String path, String content) {
        return new IndexingFileInput(
                job.serviceId(),
                job.repositoryId(),
                job.branch(),
                path,
                job.targetCommitSha(),
                content);
    }

    /**
     * Whether a failure is about the run rather than the file it surfaced on. Single-file isolation
     * and the job-level outcome must agree on this, so both ask here.
     */
    private static boolean retryable(RuntimeException failure) {
        return failure instanceof RetryableIndexingException
                || failure instanceof TransientDataAccessException
                || failure instanceof SourceClientException sourceFailure && sourceFailure.retryable();
    }

    private void handleFailure(IndexingJob job, IndexingProgress progress, RuntimeException failure) {
        boolean retryable = retryable(failure);
        SourceClientException source = failure instanceof SourceClientException client ? client : null;
        boolean deferred = source != null && source.failureType() == SourceFailureType.ADMISSION_DELAY;
        IndexingFailure recorded = deferred ? IndexingFailure.deferred(sanitizedSummary(failure))
                : IndexingFailure.of(sanitizedSummary(failure), failure, properties.recordFailureDetail());
        if (retryable && (deferred || job.attemptCount() < properties.maxAttempts())) {
            Duration delay = properties.retryDelay();
            if (source != null && source.retryAfter() != null && source.retryAfter().compareTo(delay) > 0) {
                delay = source.retryAfter();
            }
            lifecycle.retryable(job, progress, clock.instant().plus(delay), recorded);
            LOGGER.warn(
                    "Indexing job retryable service={} job={} branch={} commit={} total={} processed={} skipped={} deleted={} failed={} attempt={} durationMs={} failure={} detail={}",
                    job.serviceId(), job.id(), job.branch(), job.targetCommitSha(),
                    progress.totalFiles(), progress.processedFiles(), progress.skippedFiles(),
                    progress.deletedFiles(), progress.failedFiles(), job.attemptCount(),
                    durationMillis(job), recorded.summary(), recorded.detail());
        } else {
            lifecycle.failed(job, progress, recorded);
            LOGGER.error(
                    "Indexing job failed service={} job={} branch={} commit={} total={} processed={} skipped={} deleted={} failed={} attempt={} durationMs={} failure={} detail={}",
                    job.serviceId(), job.id(), job.branch(), job.targetCommitSha(),
                    progress.totalFiles(), progress.processedFiles(), progress.skippedFiles(),
                    progress.deletedFiles(), progress.failedFiles(), job.attemptCount(),
                    durationMillis(job), recorded.summary(), recorded.detail());
        }
    }

    private long durationMillis(IndexingJob job) {
        Instant startedAt = job.startedAt() == null ? job.createdAt() : job.startedAt();
        return Math.max(0, Duration.between(startedAt, clock.instant()).toMillis());
    }

    private static String sanitizedSummary(RuntimeException failure) {
        if (failure instanceof SourceClientException sourceFailure) {
            return "SOURCE_" + sourceFailure.failureType().name();
        }
        if (failure instanceof RetryableIndexingException) {
            return "RETRYABLE_INDEXING_FAILURE";
        }
        if (failure instanceof TransientDataAccessException) {
            return "RETRYABLE_DATABASE_FAILURE";
        }
        if (failure instanceof IndexingFileFailureLimitException) {
            return "INDEXING_FILE_FAILURE_LIMIT";
        }
        String type = failure.getClass().getSimpleName();
        return "INDEXING_FAILURE:" + (type.isBlank() ? "RuntimeException" : type);
    }
}
