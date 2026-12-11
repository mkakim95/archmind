package kz.kazdream.archmind.indexing.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import kz.kazdream.archmind.source.application.port.in.SourceChangeDataPort;
import kz.kazdream.archmind.source.application.port.in.SourceSnapshotDataPort;
import kz.kazdream.archmind.source.application.port.out.SourceClientException;
import kz.kazdream.archmind.source.domain.SourceChangeEvent;
import kz.kazdream.archmind.source.domain.SourceChangeType;
import kz.kazdream.archmind.source.domain.SourceDeliveryContext;
import kz.kazdream.archmind.indexing.application.port.out.IndexingAnalysisContextStore;
import kz.kazdream.archmind.indexing.application.port.out.IndexingFileStore;
import kz.kazdream.archmind.indexing.application.port.out.IndexingJobRepository;
import kz.kazdream.archmind.indexing.application.port.out.IndexingTechnologySummaryStore;
import kz.kazdream.archmind.indexing.application.port.out.RepositoryContextCollector;
import kz.kazdream.archmind.indexing.domain.IndexingFailure;
import kz.kazdream.archmind.indexing.domain.IndexingJob;
import kz.kazdream.archmind.indexing.domain.IndexingJobType;
import kz.kazdream.archmind.indexing.domain.IndexingProgress;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext.SnapshotFile;
import kz.kazdream.archmind.indexing.infrastructure.IndexingProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
public class SingleIndexingWorker {

    private static final Logger LOGGER = LoggerFactory.getLogger(SingleIndexingWorker.class);

    private final IndexingJobLifecycle lifecycle;
    private final IndexingJobRepository jobs;
    private final IndexingFileStore files;
    private final IndexingAnalysisContextStore analysisContexts;
    private final IndexingTechnologySummaryStore technologySummaries;
    private final SourceChangeDataPort changes;
    private final SourceSnapshotDataPort snapshots;
    private final AnalyzerPipeline analyzers;
    private final TechnologyDetectionPipeline technologies;
    private final IndexingProperties properties;
    private final IndexingFileFilter fileFilter;
    private final Clock clock;
    private final AtomicBoolean executing = new AtomicBoolean();

    @Autowired
    public SingleIndexingWorker(
            IndexingJobLifecycle lifecycle,
            IndexingJobRepository jobs,
            IndexingFileStore files,
            IndexingAnalysisContextStore analysisContexts,
            IndexingTechnologySummaryStore technologySummaries,
            SourceChangeDataPort changes,
            SourceSnapshotDataPort snapshots,
            AnalyzerPipeline analyzers,
            TechnologyDetectionPipeline technologies,
            IndexingProperties properties) {
        this(
                lifecycle,
                jobs,
                files,
                analysisContexts,
                technologySummaries,
                changes,
                snapshots,
                analyzers,
                technologies,
                properties,
                Clock.systemUTC());
    }

    SingleIndexingWorker(
            IndexingJobLifecycle lifecycle,
            IndexingJobRepository jobs,
            IndexingFileStore files,
            IndexingAnalysisContextStore analysisContexts,
            IndexingTechnologySummaryStore technologySummaries,
            SourceChangeDataPort changes,
            SourceSnapshotDataPort snapshots,
            AnalyzerPipeline analyzers,
            TechnologyDetectionPipeline technologies,
            IndexingProperties properties,
            Clock clock) {
        this.lifecycle = lifecycle;
        this.jobs = jobs;
        this.files = files;
        this.analysisContexts = analysisContexts;
        this.technologySummaries = technologySummaries;
        this.changes = changes;
        this.snapshots = snapshots;
        this.analyzers = analyzers;
        this.technologies = technologies;
        this.properties = properties;
        this.fileFilter = IndexingFileFilter.from(properties.exclusions());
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
            execute(claimed.get());
            return true;
        } finally {
            executing.set(false);
        }
    }

    private void execute(IndexingJob job) {
        IndexingProgressTracker progress = new IndexingProgressTracker(
                jobs, job.id(), clock, properties.heartbeatInterval());
        boolean unsupportedFactsCleanupAttempted = false;
        LOGGER.info(
                "Indexing job started service={} job={} branch={} commit={} type={} attempt={}",
                job.serviceId(), job.id(), job.branch(), job.targetCommitSha(), job.type(), job.attemptCount());
        try {
            if (job.type() == IndexingJobType.INCREMENTAL) {
                processIncremental(job, progress);
            } else {
                processFull(job, progress);
            }
            technologySummaries.recordTechnologySummary(job, clock.instant());
            unsupportedFactsCleanupAttempted = true;
            files.removeUnsupportedFacts(job.serviceId());
            lifecycle.embeddingPending(job, progress.current());
            IndexingProgress result = progress.current();
            LOGGER.info(
                    "Indexing analysis complete service={} job={} branch={} commit={} total={} processed={} skipped={} deleted={} embeddingStatus=PENDING",
                    job.serviceId(), job.id(), job.branch(), job.targetCommitSha(),
                    result.totalFiles(), result.processedFiles(), result.skippedFiles(), result.deletedFiles());
        } catch (IndexingCancelledException cancelled) {
            // What the run already wrote stays in the index. It is a partial commit, which is why
            // the commit is retired rather than advanced to the branch frontier.
            lifecycle.cancelled(job, progress.current());
        } catch (RuntimeException failure) {
            if (!unsupportedFactsCleanupAttempted) {
                failure = removeUnsupportedFactsAfterFailure(job, failure);
            }
            handleFailure(job, progress.current(), failure);
        }
    }

    private RuntimeException removeUnsupportedFactsAfterFailure(
            IndexingJob job, RuntimeException indexingFailure) {
        try {
            files.removeUnsupportedFacts(job.serviceId());
            return indexingFailure;
        } catch (RuntimeException cleanupFailure) {
            cleanupFailure.addSuppressed(indexingFailure);
            return cleanupFailure;
        }
    }

    private void processIncremental(IndexingJob job, IndexingProgressTracker progress) {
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
        jobs.updateCommitMetadata(
                job.id(), changeSet.targetCommit().authoredAt(), changeSet.targetCommit().committedAt());

        progress.start(changeSet.files().size());
        List<IndexingFileInput> contextInputs = changeSet.files().stream()
                .filter(changedFile -> changedFile.change().type() != SourceChangeType.DELETED)
                .filter(changedFile -> fileFilter.accepts(changedFile.change().newPath()))
                .filter(changedFile -> fileFilter.acceptsSize(changedFile.content()))
                .map(changedFile -> input(job, changedFile.change().newPath(), changedFile.content()))
                .sorted(Comparator.comparing(IndexingFileInput::path))
                .toList();
        Set<String> affectedPaths = new HashSet<>();
        changeSet.files().forEach(changedFile -> {
            affectedPaths.add(changedFile.change().oldPath());
            affectedPaths.add(changedFile.change().newPath());
        });
        RepositoryContextCollector collector = analyzers.contextCollector();
        for (IndexingFileInput file : contextInputs) {
            if (collector.accepts(file.path())) {
                collector.add(file);
                progress.tick();
            }
        }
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
        RepositoryAnalysisContext context = analysisContexts
                .loadAnalysisContext(job.repositoryId(), affectedPaths)
                .merge(collector.build());
        context.snapshotNodesByFile().keySet().forEach(file -> supportingPaths.add(file.path()));
        List<String> toRefresh = companions == null ? List.of()
                : companions.paths().stream().filter(supportingPaths::contains).toList();
        if (!toRefresh.isEmpty()) {
            progress.advance(current -> current.additionalFiles(toRefresh.size()));
        }

        for (var changedFile : changeSet.files()) {
            var change = changedFile.change();
            try {
                if (change.type() == SourceChangeType.DELETED) {
                    files.deletePath(job.serviceId(), job.repositoryId(), change.oldPath(), clock.instant());
                    progress.advance(IndexingProgress::deleted);
                } else if (!fileFilter.accepts(change.newPath()) || !fileFilter.acceptsSize(changedFile.content())) {
                    dropExcluded(job, progress, change.oldPath(), change.newPath());
                } else {
                    String pathToRemove = change.type() == SourceChangeType.RENAMED
                            ? change.oldPath()
                            : null;
                    boolean changed = processContent(
                            job, input(job, change.newPath(), changedFile.content()), pathToRemove, context);
                    progress.advance(changed ? IndexingProgress::processed : IndexingProgress::skipped);
                }
            } catch (RuntimeException failure) {
                isolateFileFailure(job, progress, change.newPath(), failure);
            }
        }
        if (companions != null) {
            analyzeSnapshotFiles(job, progress, companions, toRefresh, context);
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
    private void processFull(IndexingJob job, IndexingProgressTracker progress) {
        SnapshotFileReader snapshot = new SnapshotFileReader(
                snapshots.load(job.repository(), job.targetCommitSha()),
                properties.snapshotContentCache().toBytes(),
                fileFilter::accepts);
        jobs.updateCommitMetadata(
                job.id(), snapshot.targetCommit().authoredAt(), snapshot.targetCommit().committedAt());
        // Excluded paths are dropped from the listing, so anything indexed under an earlier
        // exclusion configuration is reconciled here as drift and removed.
        List<String> paths = snapshot.paths();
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

        RepositoryContextCollector collector = analyzers.contextCollector();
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

        analyzeSnapshotFiles(job, progress, snapshot, paths, context);
        for (String path : obsolete) {
            try {
                files.deletePath(job.serviceId(), job.repositoryId(), path, clock.instant());
                progress.advance(IndexingProgress::deleted);
            } catch (RuntimeException failure) {
                isolateFileFailure(job, progress, path, failure);
            }
        }
    }

    private void analyzeSnapshotFiles(IndexingJob job, IndexingProgressTracker progress,
                                      SnapshotFileReader snapshot, List<String> paths,
                                      RepositoryAnalysisContext context) {
        snapshot.readFiles(paths, properties.snapshotPrefetchWindow(), (path, content) -> {
            try {
                if (!fileFilter.acceptsSize(content)) {
                    dropExcluded(job, progress, path, path);
                    return;
                }
                boolean changed = processContent(job, input(job, path, content), null, context);
                progress.advance(changed ? IndexingProgress::processed : IndexingProgress::skipped);
            } catch (RuntimeException failure) {
                isolateFileFailure(job, progress, path, failure);
            }
        });
    }

    /**
     * Feeds one file to the repository-wide context collector.
     *
     * <p>A collector that cannot read one file leaves the context slightly poorer, which the
     * analysis pass reports per file if it matters. It is not a reason to cancel the run, and it is
     * not counted either: the progress counters describe the analysis pass, where this file is
     * still to be visited.
     */
    private void collectContext(
            IndexingJob job, RepositoryContextCollector collector, String path, String content) {
        try {
            if (fileFilter.acceptsSize(content)) {
                collector.add(input(job, path, content));
            }
        } catch (RuntimeException failure) {
            if (retryable(failure)) {
                throw failure;
            }
            LOGGER.warn(
                    "Indexing context file skipped service={} job={} path={} failure={} detail={}",
                    job.serviceId(), job.id(), path, sanitizedSummary(failure), detail(failure));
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
        boolean removed = files.deletePath(job.serviceId(), job.repositoryId(), newPath, clock.instant());
        if (!oldPath.equals(newPath)) {
            removed |= files.deletePath(job.serviceId(), job.repositoryId(), oldPath, clock.instant());
        }
        progress.exclude(1);
        progress.advance(removed ? IndexingProgress::deleted : IndexingProgress::skipped);
    }

    /**
     * Absorbs the failure of a single file so it cannot cancel the whole run.
     *
     * <p>A retryable failure is about the provider or the database rather than the file, so it is
     * rethrown and the job is retried as a whole. A permanent one is the file's own — unusual
     * syntax, content an analyzer cannot make sense of — and only that file is lost. The run gives
     * up once such failures pass the configured tolerance, which is what tells a broken analyzer
     * apart from an awkward file.
     */
    private void isolateFileFailure(
            IndexingJob job, IndexingProgressTracker progress, String path, RuntimeException failure) {
        // A cancellation reaches this method through the same per-file catch as a parser error, but
        // no file is at fault and the run is over: it has to pass through untouched.
        if (failure instanceof IndexingCancelledException) {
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
        if (properties.fileFailureTolerance().exceeded(current.failedFiles(), current.totalFiles())) {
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
            RepositoryAnalysisContext context) {
        String parserVersion = combinedParserVersion(input, context);
        var current = files.findCurrent(job.repositoryId(), input.path()).orElse(null);
        if (current != null
                && current.contentHash().equals(input.contentHash())
                && parserVersion.equals(current.parserVersion())) {
            if (pathToRemove != null && !pathToRemove.equals(input.path())) {
                files.deletePath(job.serviceId(), job.repositoryId(), pathToRemove, clock.instant());
            }
            return false;
        }
        var analysis = analyzers.analyze(input, context);
        var technologyDetection = technologies.detect(input);
        files.replace(
                job,
                input,
                current,
                pathToRemove,
                parserVersion,
                analysis,
                technologyDetection,
                properties.embeddingModelIdentifier(),
                clock.instant());
        return true;
    }

    private String combinedParserVersion(IndexingFileInput input, RepositoryAnalysisContext context) {
        String analysisVersion = analyzers.parserVersion(input, context);
        String technologyVersion = technologies.detectorVersion(input);
        String combined = analysisVersion + ";technology=" + technologyVersion;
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
        IndexingFailure recorded = IndexingFailure.of(
                sanitizedSummary(failure), failure, properties.recordFailureDetail());
        if (retryable && job.attemptCount() < properties.maxAttempts()) {
            Duration delay = failure instanceof SourceClientException sourceFailure
                            && sourceFailure.retryAfter() != null
                    ? sourceFailure.retryAfter()
                    : properties.retryDelay();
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
