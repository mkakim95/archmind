package kz.kazdream.archmind.indexing.application;

/**
 * A run gave up because too many of its files failed permanently.
 *
 * <p>Single-file failures are isolated, so reaching this point means the repository is failing
 * wholesale rather than in one awkward file. Retrying would repeat the same deterministic
 * failures, so the exception is not retryable.
 */
public class IndexingFileFailureLimitException extends RuntimeException {

    public IndexingFileFailureLimitException(String message, Throwable cause) {
        super(message, cause);
    }
}
