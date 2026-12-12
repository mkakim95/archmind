package kz.kazdream.archmind.indexing.infrastructure;

import java.time.Duration;
import java.util.List;
import kz.kazdream.archmind.indexing.application.port.out.SourceScopeClassifier.SourceRole;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.util.unit.DataSize;

@ConfigurationProperties(prefix = "archmind.indexing")
public record IndexingProperties(
        Duration leaseDuration,
        Duration heartbeatInterval,
        Duration retryDelay,
        int maxAttempts,
        boolean recordFailureDetail,
        DataSize snapshotContentCache,
        int snapshotPrefetchWindow,
        Exclusions exclusions,
        FileFailureTolerance fileFailureTolerance,
        String embeddingModelIdentifier) {

    public IndexingProperties {
        requirePositive(leaseDuration, "lease-duration");
        requirePositive(heartbeatInterval, "heartbeat-interval");
        requirePositive(retryDelay, "retry-delay");
        if (snapshotContentCache == null || snapshotContentCache.isNegative()) {
            throw new IllegalArgumentException(
                    "archmind.indexing.snapshot-content-cache must not be negative");
        }
        if (snapshotPrefetchWindow < 1 || snapshotPrefetchWindow > 32) {
            throw new IllegalArgumentException(
                    "archmind.indexing.snapshot-prefetch-window must be between 1 and 32");
        }
        if (heartbeatInterval.compareTo(leaseDuration) >= 0) {
            throw new IllegalArgumentException(
                    "archmind.indexing.heartbeat-interval must be shorter than lease-duration");
        }
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("archmind.indexing.max-attempts must be positive");
        }
        if (embeddingModelIdentifier == null || embeddingModelIdentifier.isBlank()) {
            throw new IllegalArgumentException(
                    "archmind.indexing.embedding-model-identifier must not be blank");
        }
        exclusions = exclusions == null ? Exclusions.none() : exclusions;
        fileFailureTolerance =
                fileFailureTolerance == null ? FileFailureTolerance.none() : fileFailureTolerance;
    }

    /**
     * Which files of a commit are kept out of the index entirely.
     *
     * <p>Repository layout is arbitrary input, so ArchMind cannot know which paths of a given
     * repository hold source and which hold lock files, build output, vendored dependencies,
     * generated code, or binary assets. Every rule is therefore configuration rather than built-in
     * knowledge, and the shipped defaults are only a starting point an operator may replace.
     *
     * <p>Path rules are evaluated against the file listing of a commit before any content is read,
     * so an excluded file is never downloaded, chunked, embedded, or stored. The size rule needs
     * the file text and is applied before analysis, so it saves the analysis and embedding work but
     * not the download.
     */
    public record Exclusions(
            List<String> pathPatterns, List<String> extensions, DataSize maxFileSize,
            List<ScopeOverride> scopeOverrides) {

        public Exclusions(List<String> pathPatterns, List<String> extensions, DataSize maxFileSize) {
            this(pathPatterns, extensions, maxFileSize, List.of());
        }

        @ConstructorBinding
        public Exclusions {
            scopeOverrides = scopeOverrides == null ? List.of() : List.copyOf(scopeOverrides);
            pathPatterns = pathPatterns == null ? List.of() : List.copyOf(pathPatterns);
            extensions = extensions == null ? List.of() : List.copyOf(extensions);
            if (maxFileSize != null && maxFileSize.isNegative()) {
                throw new IllegalArgumentException(
                        "archmind.indexing.exclusions.max-file-size must not be negative");
            }
        }

        /** No explicit exclusions or overrides. Adapter scope classification still applies. */
        public static Exclusions none() {
            return new Exclusions(List.of(), List.of(), null);
        }

        /** Zero and absent both mean the size rule is disabled. */
        public boolean limitsFileSize() {
            return maxFileSize != null && maxFileSize.toBytes() > 0;
        }
    }

    public record ScopeOverride(String pattern, SourceRole role) {
        public ScopeOverride {
            if (pattern == null || pattern.isBlank() || role == null) {
                throw new IllegalArgumentException("A source scope override requires a pattern and role");
            }
            pattern = pattern.strip();
        }
    }

    /** Early abort thresholds only. Even one failed required input prevents publication. */
    public record FileFailureTolerance(int minFailedFiles, double maxFailedFileRatio) {

        public FileFailureTolerance {
            if (minFailedFiles < 0) {
                throw new IllegalArgumentException(
                        "archmind.indexing.file-failure-tolerance.min-failed-files must not be negative");
            }
            if (maxFailedFileRatio < 0 || maxFailedFileRatio > 1) {
                throw new IllegalArgumentException(
                        "archmind.indexing.file-failure-tolerance.max-failed-file-ratio must be between 0 and 1");
            }
        }

        /** Aborts on the first failing file. */
        public static FileFailureTolerance none() {
            return new FileFailureTolerance(0, 0);
        }

        /** Whether a run that has failed on {@code failedFiles} of {@code totalFiles} should abort. */
        public boolean exceeded(int failedFiles, int totalFiles) {
            return failedFiles > minFailedFiles
                    && failedFiles > Math.floor(maxFailedFileRatio * Math.max(0, totalFiles));
        }
    }

    private static void requirePositive(Duration value, String property) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException("archmind.indexing." + property + " must be positive");
        }
    }
}
