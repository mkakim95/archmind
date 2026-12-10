package kz.kazdream.archmind.indexing.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.time.Instant;
import java.util.UUID;
import kz.kazdream.archmind.indexing.application.port.out.EmbeddingReadinessStore;
import kz.kazdream.archmind.indexing.application.port.out.IndexingAnalysisContextStore;
import kz.kazdream.archmind.indexing.application.port.out.IndexingFileStore;
import kz.kazdream.archmind.indexing.application.port.out.IndexingTechnologySummaryStore;
import kz.kazdream.archmind.indexing.domain.IndexingJob;
import kz.kazdream.archmind.indexing.domain.analysis.FileAnalysisResult;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.indexing.domain.technology.FileTechnologyDetection;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;

class IndexingPersistenceAdapterStructureTest {

    @Test
    void keepsOneJdbcAdapterPerIndexingPort() {
        assertThat(JdbcIndexingFileStore.class.getInterfaces())
                .containsExactly(IndexingFileStore.class);
        assertThat(JdbcIndexingAnalysisContextStore.class.getInterfaces())
                .containsExactly(IndexingAnalysisContextStore.class);
        assertThat(JdbcIndexingTechnologySummaryStore.class.getInterfaces())
                .containsExactly(IndexingTechnologySummaryStore.class);
        assertThat(JdbcEmbeddingReadinessStore.class.getInterfaces())
                .containsExactly(EmbeddingReadinessStore.class);
        assertThat(Modifier.isPublic(IndexingPersistenceSupport.class.getModifiers()))
                .isFalse();
    }

    @Test
    void keepsAtomicWritesAtTransactionalAdapterBoundaries() throws NoSuchMethodException {
        assertTransactional(JdbcIndexingFileStore.class.getMethod(
                "replace",
                IndexingJob.class,
                IndexingFileInput.class,
                IndexingFileStore.CurrentFile.class,
                String.class,
                String.class,
                FileAnalysisResult.class,
                FileTechnologyDetection.class,
                String.class,
                Instant.class));
        // The overload that looks the active row up itself must take that read inside the same
        // transaction as the write it decides.
        assertTransactional(JdbcIndexingFileStore.class.getMethod(
                "replace",
                IndexingJob.class,
                IndexingFileInput.class,
                String.class,
                String.class,
                FileAnalysisResult.class,
                FileTechnologyDetection.class,
                String.class,
                Instant.class));
        assertTransactional(JdbcIndexingFileStore.class.getMethod(
                "deletePath",
                UUID.class,
                UUID.class,
                String.class,
                Instant.class));
        assertTransactional(JdbcIndexingTechnologySummaryStore.class.getMethod(
                "recordTechnologySummary", IndexingJob.class, Instant.class));
    }

    private static void assertTransactional(Method method) {
        assertThat(method.isAnnotationPresent(Transactional.class))
                .as("%s must remain transactional", method)
                .isTrue();
    }
}
