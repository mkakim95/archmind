package kz.kazdream.archmind.indexing.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class IndexingJobStatusTest {

    @Test
    void permitsOnlyTheDurableLifecycleTransitions() {
        assertThat(IndexingJobStatus.ACCEPTED.canTransitionTo(IndexingJobStatus.RUNNING)).isTrue();
        assertThat(IndexingJobStatus.ACCEPTED.canTransitionTo(IndexingJobStatus.SUPERSEDED)).isTrue();
        assertThat(IndexingJobStatus.RUNNING.canTransitionTo(IndexingJobStatus.COMPLETED)).isTrue();
        assertThat(IndexingJobStatus.RUNNING.canTransitionTo(IndexingJobStatus.RETRYABLE)).isTrue();
        assertThat(IndexingJobStatus.RUNNING.canTransitionTo(IndexingJobStatus.FAILED)).isTrue();
        assertThat(IndexingJobStatus.RUNNING.canTransitionTo(IndexingJobStatus.SUPERSEDED)).isTrue();
        assertThat(IndexingJobStatus.RETRYABLE.canTransitionTo(IndexingJobStatus.RUNNING)).isTrue();
        assertThat(IndexingJobStatus.RETRYABLE.canTransitionTo(IndexingJobStatus.SUPERSEDED)).isTrue();
        assertThat(IndexingJobStatus.COMPLETED.canTransitionTo(IndexingJobStatus.RUNNING)).isFalse();
        assertThat(IndexingJobStatus.FAILED.canTransitionTo(IndexingJobStatus.RUNNING)).isFalse();
        assertThat(IndexingJobStatus.SUPERSEDED.canTransitionTo(IndexingJobStatus.RUNNING)).isFalse();
    }

    @Test
    void allowsAnOperatorToStopAJobOnlyBeforeItsResultIsBeingSettled() {
        assertThat(IndexingJobStatus.ACCEPTED.canTransitionTo(IndexingJobStatus.CANCELLED)).isTrue();
        assertThat(IndexingJobStatus.RETRYABLE.canTransitionTo(IndexingJobStatus.CANCELLED)).isTrue();
        assertThat(IndexingJobStatus.RUNNING.canTransitionTo(IndexingJobStatus.CANCELLED)).isTrue();
        assertThat(IndexingJobStatus.CANCELLED.canTransitionTo(IndexingJobStatus.RUNNING)).isFalse();
    }

    @Test
    void treatsOnlyUnfinishedStatusesAsWorthWatching() {
        assertThat(IndexingJobStatus.ACCEPTED.isActive()).isTrue();
        assertThat(IndexingJobStatus.RUNNING.isActive()).isTrue();
        assertThat(IndexingJobStatus.RETRYABLE.isActive()).isTrue();
        assertThat(IndexingJobStatus.COMPLETED.isActive()).isFalse();
        assertThat(IndexingJobStatus.FAILED.isActive()).isFalse();
        assertThat(IndexingJobStatus.SUPERSEDED.isActive()).isFalse();
        assertThat(IndexingJobStatus.CANCELLED.isActive()).isFalse();
    }
}
