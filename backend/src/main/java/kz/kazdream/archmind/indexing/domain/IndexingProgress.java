package kz.kazdream.archmind.indexing.domain;

/**
 * The file counters of one indexing run.
 *
 * <p>The first five describe what happened to the files the run indexed. The last three describe
 * what the run did outside that set: files an exclusion rule kept it from ever reading, and the
 * repository-wide context pass a full index performs before it analyzes anything. Without those,
 * a run that spends minutes reading context reports no movement at all, and an index far smaller
 * than its repository offers no reason for the difference.
 */
public record IndexingProgress(
        int totalFiles,
        int processedFiles,
        int skippedFiles,
        int deletedFiles,
        int failedFiles,
        int excludedFiles,
        int contextTotalFiles,
        int contextReadFiles) {

    public IndexingProgress {
        if (totalFiles < 0 || processedFiles < 0 || skippedFiles < 0
                || deletedFiles < 0 || failedFiles < 0 || excludedFiles < 0
                || contextTotalFiles < 0 || contextReadFiles < 0) {
            throw new IllegalArgumentException("progress counts must not be negative");
        }
        if (contextReadFiles > contextTotalFiles) {
            throw new IllegalArgumentException("context files read must not exceed the context total");
        }
    }

    public IndexingProgress(
            int totalFiles, int processedFiles, int skippedFiles, int deletedFiles, int failedFiles) {
        this(totalFiles, processedFiles, skippedFiles, deletedFiles, failedFiles, 0, 0, 0);
    }

    public static IndexingProgress started(int totalFiles) {
        return new IndexingProgress(totalFiles, 0, 0, 0, 0);
    }

    /** Includes unchanged files newly discovered to own evidence for the changed snapshot. */
    public IndexingProgress additionalFiles(int count) {
        return new IndexingProgress(totalFiles + count, processedFiles, skippedFiles, deletedFiles,
                failedFiles, excludedFiles, contextTotalFiles, contextReadFiles);
    }

    public IndexingProgress processed() {
        return new IndexingProgress(totalFiles, processedFiles + 1, skippedFiles, deletedFiles,
                failedFiles, excludedFiles, contextTotalFiles, contextReadFiles);
    }

    public IndexingProgress skipped() {
        return new IndexingProgress(totalFiles, processedFiles, skippedFiles + 1, deletedFiles,
                failedFiles, excludedFiles, contextTotalFiles, contextReadFiles);
    }

    public IndexingProgress deleted() {
        return new IndexingProgress(totalFiles, processedFiles, skippedFiles, deletedFiles + 1,
                failedFiles, excludedFiles, contextTotalFiles, contextReadFiles);
    }

    public IndexingProgress failed() {
        return new IndexingProgress(totalFiles, processedFiles, skippedFiles, deletedFiles,
                failedFiles + 1, excludedFiles, contextTotalFiles, contextReadFiles);
    }

    /**
     * Records files an exclusion rule kept out of the run.
     *
     * <p>Excluded files are counted apart from {@code totalFiles} on purpose. A full index removes
     * them from the listing before it counts anything, while an incremental run meets them one at
     * a time inside a change set it has already counted. Keeping them in their own counter means
     * the same number describes both.
     */
    public IndexingProgress excluded(int count) {
        return new IndexingProgress(totalFiles, processedFiles, skippedFiles, deletedFiles,
                failedFiles, excludedFiles + count, contextTotalFiles, contextReadFiles);
    }

    /** Announces how many files the repository-wide context pass will read. */
    public IndexingProgress contextStarted(int contextTotalFiles) {
        return new IndexingProgress(totalFiles, processedFiles, skippedFiles, deletedFiles,
                failedFiles, excludedFiles, contextTotalFiles, 0);
    }

    public IndexingProgress contextRead() {
        return new IndexingProgress(totalFiles, processedFiles, skippedFiles, deletedFiles,
                failedFiles, excludedFiles, contextTotalFiles, contextReadFiles + 1);
    }
}
