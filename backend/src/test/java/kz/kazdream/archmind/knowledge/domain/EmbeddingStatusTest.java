package kz.kazdream.archmind.knowledge.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class EmbeddingStatusTest {

    @Test
    void allowsRetryAndTerminalLifecycleTransitions() {
        assertThat(EmbeddingStatus.PENDING.canTransitionTo(EmbeddingStatus.READY)).isTrue();
        assertThat(EmbeddingStatus.PENDING.canTransitionTo(EmbeddingStatus.FAILED)).isTrue();
        assertThat(EmbeddingStatus.FAILED.canTransitionTo(EmbeddingStatus.PENDING)).isTrue();
        assertThat(EmbeddingStatus.READY.canTransitionTo(EmbeddingStatus.DELETED)).isTrue();
        assertThat(EmbeddingStatus.DELETED.canTransitionTo(EmbeddingStatus.PENDING)).isFalse();
    }
}
