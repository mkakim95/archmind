package kz.kazdream.archmind.indexing.infrastructure.web;

import java.util.UUID;

/**
 * The result of asking a job to stop.
 *
 * <p>{@code outcome} says what the request achieved, {@code status} what the job is now. They
 * differ while a running job is winding down: the request was accepted, and the job is still
 * running until it reaches its next file boundary.
 */
public record IndexingCancellationView(UUID jobId, String outcome, String status) {}
