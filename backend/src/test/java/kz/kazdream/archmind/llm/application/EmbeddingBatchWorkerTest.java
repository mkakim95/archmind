package kz.kazdream.archmind.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import kz.kazdream.archmind.llm.EmbeddingProperties;
import kz.kazdream.archmind.llm.application.port.out.EmbeddingModelException;
import kz.kazdream.archmind.llm.application.port.out.EmbeddingModelPort;
import kz.kazdream.archmind.llm.application.port.out.EmbeddingWorkStore;
import kz.kazdream.archmind.llm.application.port.out.EmbeddingWorkStore.EmbeddingWork;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class EmbeddingBatchWorkerTest {

    private static final Instant NOW = Instant.parse("2026-07-22T03:00:00Z");
    private static final UUID EMBEDDING_ID = UUID.randomUUID();
    private static final UUID CHUNK_ID = UUID.randomUUID();

    private EmbeddingWorkStore store;
    private EmbeddingModelPort model;
    private EmbeddingBatchWorker worker;

    @BeforeEach
    void setUp() {
        store = mock(EmbeddingWorkStore.class);
        model = mock(EmbeddingModelPort.class);
        worker = new EmbeddingBatchWorker(
                properties(true), store, model, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void storesVectorsForTheClaimedEmbeddings() {
        EmbeddingWork work = work(1);
        when(store.claimPending(eq(16), eq(NOW), eq(NOW.minusSeconds(120)), any()))
                .thenReturn(List.of(work));
        float[] vector = new float[768];
        vector[0] = 1;
        when(model.embed(List.of(work.content()))).thenReturn(List.of(vector));

        assertThat(worker.processAvailableBatch()).isOne();

        ArgumentCaptor<UUID> token = ArgumentCaptor.forClass(UUID.class);
        verify(store).markReady(eq(EMBEDDING_ID), token.capture(), eq(vector), eq(NOW));
    }

    @Test
    void releasesTransientFailuresWithBoundedRetry() {
        EmbeddingWork work = work(2);
        when(store.claimPending(eq(16), eq(NOW), eq(NOW.minusSeconds(120)), any()))
                .thenReturn(List.of(work));
        when(model.embed(any())).thenThrow(new EmbeddingModelException("timeout", true));

        worker.processAvailableBatch();

        verify(store).releaseForRetry(
                eq(EMBEDDING_ID), any(), eq(NOW.plusSeconds(30)), eq("EMBEDDING_PROVIDER_TRANSIENT"));
        verify(store, never()).markFailed(any(), any(), any(), any());
    }

    @Test
    void permanentFailureOnlyFailsEmbedding() {
        EmbeddingWork work = work(1);
        when(store.claimPending(eq(16), eq(NOW), eq(NOW.minusSeconds(120)), any()))
                .thenReturn(List.of(work));
        when(model.embed(any())).thenThrow(new EmbeddingModelException("bad request", false));
        worker.processAvailableBatch();

        verify(store).markFailed(eq(EMBEDDING_ID), any(), eq("EMBEDDING_PROVIDER_PERMANENT"), eq(NOW));
    }

    @Test
    void exhaustsTransientRetriesOnTheLastAllowedAttempt() {
        when(store.claimPending(eq(16), eq(NOW), eq(NOW.minusSeconds(120)), any()))
                .thenReturn(List.of(work(5)));
        when(model.embed(any())).thenThrow(new EmbeddingModelException("timeout", true));

        worker.processAvailableBatch();

        verify(store).markFailed(eq(EMBEDDING_ID), any(), eq("EMBEDDING_RETRY_EXHAUSTED"), eq(NOW));
        verify(store, never()).releaseForRetry(any(), any(), any(), any());
    }

    @Test
    void disabledWorkerLeavesTheQueueUntouched() {
        var disabled = new EmbeddingBatchWorker(properties(false), store, model);
        disabled.poll();
        assertThat(disabled.processAvailableBatch()).isZero();
        org.mockito.Mockito.verifyNoInteractions(store, model);
    }

    private static EmbeddingWork work(int attempt) {
        return new EmbeddingWork(
                EMBEDDING_ID,
                CHUNK_ID,
                "class Orders {}",
                "a".repeat(64),
                EmbeddingProperties.APPROVED_MODEL,
                attempt);
    }

    private static EmbeddingProperties properties(boolean enabled) {
        return new EmbeddingProperties(
                enabled,
                "openai-compatible",
                URI.create("http://localhost:11434/v1"),
                "nomic-embed-text:v1.5",
                "1.5.0",
                768,
                "COSINE",
                "",
                "COMPANY_NETWORK_ONLY",
                16,
                5,
                Duration.ofSeconds(1),
                Duration.ofSeconds(30),
                Duration.ofMinutes(2),
                Duration.ofSeconds(3),
                Duration.ofSeconds(30));
    }
}

