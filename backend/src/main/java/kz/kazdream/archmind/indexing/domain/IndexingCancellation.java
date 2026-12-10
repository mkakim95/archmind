package kz.kazdream.archmind.indexing.domain;

/**
 * What asking a job to stop achieved.
 *
 * <p>A job that has not been claimed yet can be stopped in the same statement that reads it. A run
 * already in progress holds a lease and a partially written index, so it is only asked to stop and
 * ends itself at the next file boundary. Anything already finished cannot be stopped at all, which
 * is a normal outcome of two operators looking at the same page rather than an error.
 */
public enum IndexingCancellation {
    CANCELLED,
    CANCELLATION_REQUESTED,
    ALREADY_FINISHED
}
