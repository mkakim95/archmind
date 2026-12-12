package kz.kazdream.archmind.indexing.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;
import kz.kazdream.archmind.indexing.application.port.out.IndexingJobRepository;
import kz.kazdream.archmind.indexing.domain.IndexingProgress;
import org.junit.jupiter.api.Test;

class IndexingProgressTrackerTest {

    private static final Instant NOW = Instant.parse("2026-07-21T12:00:00Z");
    private static final Duration INTERVAL = Duration.ofSeconds(2);

    private final IndexingJobRepository jobs = mock(IndexingJobRepository.class);
    private final UUID token = UUID.randomUUID();
    private final UUID jobId = UUID.randomUUID();

    @Test
    void writesOneHeartbeatPerThrottlingWindowInsteadOfOnePerFile() {
        AdvancingClock clock = new AdvancingClock(NOW);
        IndexingProgressTracker tracker = new IndexingProgressTracker(jobs, jobId, token, clock, INTERVAL);

        tracker.start(10);
        for (int file = 0; file < 10; file++) {
            clock.advance(Duration.ofMillis(500));
            tracker.advance(IndexingProgress::processed);
        }

        verify(jobs).heartbeat(jobId, token, IndexingProgress.started(10), NOW);
        verify(jobs).heartbeat(jobId, token, new IndexingProgress(10, 4, 0, 0, 0), NOW.plusSeconds(2));
        verify(jobs).heartbeat(jobId, token, new IndexingProgress(10, 8, 0, 0, 0), NOW.plusSeconds(4));
        verify(jobs, times(3)).heartbeat(eq(jobId), eq(token), any(), any());
        // The two files indexed after the last write stay in memory; the terminal transition
        // persists them along with the job status.
        assertThat(tracker.current()).isEqualTo(new IndexingProgress(10, 10, 0, 0, 0));
    }

    @Test
    void keepsCountingEveryOutcomeWhileTheWindowIsClosed() {
        AdvancingClock clock = new AdvancingClock(NOW);
        IndexingProgressTracker tracker = new IndexingProgressTracker(jobs, jobId, token, clock, INTERVAL);

        tracker.start(4);
        tracker.advance(IndexingProgress::processed);
        tracker.advance(IndexingProgress::skipped);
        tracker.advance(IndexingProgress::deleted);
        tracker.advance(IndexingProgress::failed);

        assertThat(tracker.current()).isEqualTo(new IndexingProgress(4, 1, 1, 1, 1));
        verify(jobs, times(1)).heartbeat(eq(jobId), eq(token), any(), any());
    }

    @Test
    void startPublishesTheFileCountAndOpensAFreshWindow() {
        AdvancingClock clock = new AdvancingClock(NOW);
        clock.advance(Duration.ofSeconds(30));
        IndexingProgressTracker tracker = new IndexingProgressTracker(jobs, jobId, token, clock, INTERVAL);
        clock.advance(Duration.ofSeconds(30));

        tracker.start(2);
        clock.advance(Duration.ofMillis(1500));
        tracker.advance(IndexingProgress::processed);

        // Without the reset, the 60s spent claiming and loading the repository would make the
        // very first file look overdue for a write.
        verify(jobs).heartbeat(jobId, token, IndexingProgress.started(2), NOW.plusSeconds(60));
        verify(jobs, times(1)).heartbeat(eq(jobId), eq(token), any(), any());
    }

    @Test
    void reportsTheContextPassSoAWorkingJobIsNotMistakenForAStuckOne() {
        AdvancingClock clock = new AdvancingClock(NOW);
        IndexingProgressTracker tracker = new IndexingProgressTracker(jobs, jobId, token, clock, INTERVAL);

        tracker.start(10);
        tracker.startContext(3);
        for (int file = 0; file < 3; file++) {
            clock.advance(Duration.ofSeconds(1));
            tracker.advanceContext();
        }

        // Every file counter is still zero here, so the context total and its progress are the
        // only evidence that the job is doing anything at all.
        assertThat(tracker.current()).isEqualTo(new IndexingProgress(10, 0, 0, 0, 0, 0, 3, 3));
        verify(jobs).heartbeat(jobId, token, new IndexingProgress(10, 0, 0, 0, 0, 0, 3, 0), NOW);
        verify(jobs).heartbeat(
                jobId, token, new IndexingProgress(10, 0, 0, 0, 0, 0, 3, 2), NOW.plusSeconds(2));
    }

    @Test
    void countsExcludedFilesApartFromTheFilesItIndexes() {
        AdvancingClock clock = new AdvancingClock(NOW);
        IndexingProgressTracker tracker = new IndexingProgressTracker(jobs, jobId, token, clock, INTERVAL);

        tracker.start(4);
        tracker.exclude(120);
        tracker.exclude(0);
        tracker.advance(IndexingProgress::processed);

        assertThat(tracker.current()).isEqualTo(new IndexingProgress(4, 1, 0, 0, 0, 120, 0, 0));
    }

    @Test
    void endsTheRunAsSoonAsAHeartbeatReportsACancellation() {
        AdvancingClock clock = new AdvancingClock(NOW);
        when(jobs.heartbeat(eq(jobId), eq(token), any(), any())).thenReturn(false, true);
        IndexingProgressTracker tracker = new IndexingProgressTracker(jobs, jobId, token, clock, INTERVAL);

        tracker.start(10);
        clock.advance(INTERVAL);

        // The heartbeat is the only place the run touches its own row, so it is where a stop is
        // noticed: the counters reached so far are written, then the run unwinds.
        assertThatThrownBy(() -> tracker.advance(IndexingProgress::processed))
                .isInstanceOf(IndexingCancelledException.class);
        verify(jobs).heartbeat(jobId, token, new IndexingProgress(10, 1, 0, 0, 0), NOW.plus(INTERVAL));
    }

    private static final class AdvancingClock extends Clock {

        private Instant now;

        private AdvancingClock(Instant now) {
            this.now = now;
        }

        private void advance(Duration amount) {
            now = now.plus(amount);
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }
}
