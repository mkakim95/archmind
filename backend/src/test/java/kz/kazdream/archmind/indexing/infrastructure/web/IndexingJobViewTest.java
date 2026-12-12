package kz.kazdream.archmind.indexing.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import kz.kazdream.archmind.indexing.domain.IndexingJob;
import kz.kazdream.archmind.source.domain.SourceProvider;
import kz.kazdream.archmind.indexing.domain.IndexingJobStatus;
import kz.kazdream.archmind.indexing.domain.IndexingJobType;
import kz.kazdream.archmind.indexing.domain.IndexingTrigger;
import org.junit.jupiter.api.Test;

class IndexingJobViewTest {

    private static final Instant NOW = Instant.parse("2026-07-22T05:00:00Z");

    @Test
    void exposesFinishedJobDurationInMilliseconds() {
        assertThat(IndexingJobView.from(job(NOW.minusSeconds(50), NOW.minusSeconds(10)))
                        .durationMillis())
                .isEqualTo(40_000L);
    }

    @Test
    void leavesDurationUnknownUntilTheJobFinishes() {
        assertThat(IndexingJobView.from(job(NOW.minusSeconds(50), null)).durationMillis())
                .isNull();
    }

    @Test
    void reportsAPendingCancellationOnlyWhileTheRunCanStillActOnIt() {
        IndexingJob running = job(NOW.minusSeconds(50), null);

        assertThat(IndexingJobView.from(running).cancellationRequested()).isFalse();
        assertThat(IndexingJobView.from(cancelRequestedAt(running, NOW)).cancellationRequested())
                .isTrue();
        // Once the run has stopped, the request is history: the status says what became of it, and
        // a page that kept reading "stopping" would never settle.
        assertThat(IndexingJobView.from(
                        cancelRequestedAt(job(NOW.minusSeconds(50), NOW.minusSeconds(10)), NOW))
                        .cancellationRequested())
                .isFalse();
    }

    private static IndexingJob cancelRequestedAt(IndexingJob job, Instant requestedAt) {
        return new IndexingJob(
                job.id(),
                job.indexedCommitId(),
                job.serviceId(),
                job.repositoryId(),
                job.branchId(),
                job.provider(),
                job.projectId(),
                job.repositoryUrl(),
                job.branch(),
                job.targetCommitSha(),
                job.beforeCommitSha(),
                job.idempotencyKey(),
                job.type(),
                job.trigger(),
                job.status(),
                job.attemptCount(),
                job.totalFiles(),
                job.processedFiles(),
                job.skippedFiles(),
                job.deletedFiles(),
                job.failedFiles(),
                job.excludedFiles(),
                job.contextTotalFiles(),
                job.contextReadFiles(),
                job.createdAt(),
                job.startedAt(),
                job.finishedAt(),
                job.claimAt(),
                job.heartbeatAt(),
                job.availableAt(),
                requestedAt,
                job.failureSummary(),
                job.failureDetail(), UUID.randomUUID());
    }

    private static IndexingJob job(Instant startedAt, Instant finishedAt) {
        UUID repositoryId = UUID.randomUUID();
        UUID branchId = UUID.randomUUID();
        String commit = "a".repeat(40);
        return new IndexingJob(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                repositoryId,
                branchId,
                SourceProvider.GITLAB,
                101,
                "https://gitlab.example.com/team/orders.git",
                "main",
                commit,
                null,
                IndexingJob.idempotencyKey(repositoryId, branchId, commit),
                IndexingJobType.FULL,
                IndexingTrigger.MANUAL,
                finishedAt == null ? IndexingJobStatus.RUNNING : IndexingJobStatus.COMPLETED,
                1,
                1,
                1,
                0,
                0,
                0,
                0,
                0,
                0,
                NOW.minusSeconds(60),
                startedAt,
                finishedAt,
                startedAt,
                startedAt,
                NOW.minusSeconds(60),
                null,
                null,
                null, UUID.randomUUID());
    }
}
