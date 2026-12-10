package kz.kazdream.archmind.indexing.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.time.Instant;
import java.util.UUID;
import kz.kazdream.archmind.indexing.domain.IndexingFailure;
import kz.kazdream.archmind.indexing.domain.IndexingJobRequest;
import kz.kazdream.archmind.indexing.domain.IndexingProgress;
import kz.kazdream.archmind.linking.application.port.in.ArchitectureReconciliationRequestPort;
import kz.kazdream.archmind.linking.application.port.out.ArchitectureReconciliationJobStore;
import kz.kazdream.archmind.linking.infrastructure.persistence.JdbcArchitectureReconciliationJobStore;
import kz.kazdream.archmind.linking.infrastructure.persistence.JdbcArchitectureReconciliationQueue;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;

class JdbcPersistenceFacadeContractTest {

    @Test
    void reconciliationPortsHaveDedicatedTransactionalAdapters() {
        assertThat(JdbcArchitectureReconciliationQueue.class)
                .isAssignableTo(ArchitectureReconciliationRequestPort.class);
        assertThat(ArchitectureReconciliationJobStore.class
                        .isAssignableFrom(JdbcArchitectureReconciliationQueue.class))
                .isFalse();
        assertThat(JdbcArchitectureReconciliationJobStore.class)
                .isAssignableTo(ArchitectureReconciliationJobStore.class);
        assertThat(ArchitectureReconciliationRequestPort.class
                        .isAssignableFrom(JdbcArchitectureReconciliationJobStore.class))
                .isFalse();

        assertTransactional(
                JdbcArchitectureReconciliationQueue.class,
                "request",
                UUID.class,
                UUID.class,
                String.class);
        assertTransactional(
                JdbcArchitectureReconciliationQueue.class,
                "requestAffectedBy",
                UUID.class,
                String.class);
        assertTransactional(
                JdbcArchitectureReconciliationJobStore.class,
                "claimNext",
                Instant.class,
                Instant.class);
        assertTransactional(
                JdbcArchitectureReconciliationJobStore.class,
                "heartbeat",
                UUID.class,
                int.class,
                Instant.class);
        assertTransactional(
                JdbcArchitectureReconciliationJobStore.class,
                "markCompleted",
                UUID.class,
                int.class,
                Instant.class);
        assertTransactional(
                JdbcArchitectureReconciliationJobStore.class,
                "markSuperseded",
                UUID.class,
                int.class,
                String.class,
                Instant.class);
        assertTransactional(
                JdbcArchitectureReconciliationJobStore.class,
                "markRetryable",
                UUID.class,
                int.class,
                String.class,
                Instant.class,
                Instant.class);
        assertTransactional(
                JdbcArchitectureReconciliationJobStore.class,
                "markFailed",
                UUID.class,
                int.class,
                String.class,
                Instant.class);
        assertTransactional(
                JdbcArchitectureReconciliationJobStore.class,
                "recoverLostRequests",
                Instant.class);
    }

    @Test
    void indexingMultiStatementOperationsRemainTransactionalAtThePortFacade() {
        assertTransactional(
                JdbcIndexingJobRepository.class,
                "accept",
                IndexingJobRequest.class,
                Instant.class);
        assertTransactional(
                JdbcIndexingJobRepository.class,
                "claimNext",
                Instant.class,
                Instant.class);
        assertTransactional(
                JdbcIndexingJobRepository.class,
                "markEmbeddingPending",
                UUID.class,
                IndexingProgress.class,
                Instant.class);
        assertTransactional(
                JdbcIndexingJobRepository.class,
                "markRetryable",
                UUID.class,
                IndexingProgress.class,
                Instant.class,
                IndexingFailure.class,
                Instant.class);
        assertTransactional(
                JdbcIndexingJobRepository.class,
                "markFailed",
                UUID.class,
                IndexingProgress.class,
                IndexingFailure.class,
                Instant.class);
        assertTransactional(
                JdbcIndexingJobRepository.class,
                "markCompleted",
                UUID.class,
                Instant.class);
        assertTransactional(
                JdbcIndexingJobRepository.class,
                "markCancelled",
                UUID.class,
                IndexingProgress.class,
                Instant.class);
        assertTransactional(
                JdbcIndexingJobRepository.class,
                "requestCancellation",
                UUID.class,
                Instant.class);
    }

    private static void assertTransactional(
            Class<?> type, String methodName, Class<?>... parameterTypes) {
        Method method;
        try {
            method = type.getDeclaredMethod(methodName, parameterTypes);
        } catch (NoSuchMethodException exception) {
            throw new AssertionError(exception);
        }
        assertThat(method.isAnnotationPresent(Transactional.class)).isTrue();
    }
}
