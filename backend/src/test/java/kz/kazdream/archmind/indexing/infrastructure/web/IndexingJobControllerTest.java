package kz.kazdream.archmind.indexing.infrastructure.web;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Optional;
import java.util.UUID;
import kz.kazdream.archmind.indexing.application.IndexingJobLifecycle;
import kz.kazdream.archmind.llm.application.port.out.EmbeddingCoverageStore;
import kz.kazdream.archmind.servicecatalog.application.CatalogServiceReference;
import kz.kazdream.archmind.servicecatalog.application.port.in.CatalogLookup;
import kz.kazdream.archmind.servicecatalog.application.port.out.ManualFullReindexPort;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class IndexingJobControllerTest {
    private static final String RETRY = "/api/services/{serviceId}/embeddings/retry";
    private final UUID id = UUID.randomUUID();
    private final CatalogLookup catalog = mock(CatalogLookup.class);
    private final EmbeddingCoverageStore coverage = mock(EmbeddingCoverageStore.class);
    private final ManualFullReindexPort reindex = mock(ManualFullReindexPort.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(
            new IndexingJobController(mock(IndexingJobLifecycle.class), catalog, reindex, coverage)).build();

    @Test
    void returnsServiceScopedRetryCountWithoutReindexing() throws Exception {
        when(catalog.findService(id)).thenReturn(Optional.of(service(true)));
        when(coverage.requeueFailed(id)).thenReturn(2, 0);
        mvc.perform(post(RETRY, id)).andExpect(status().isOk()).andExpect(jsonPath("$.requeued").value(2));
        mvc.perform(post(RETRY, id)).andExpect(status().isOk()).andExpect(jsonPath("$.requeued").value(0));
        verifyNoInteractions(reindex);
    }

    @Test
    void rejectsUnknownAndInactiveServicesBeforeRetrying() throws Exception {
        mvc.perform(post(RETRY, id)).andExpect(status().isNotFound());
        when(catalog.findService(id)).thenReturn(Optional.of(service(false)));
        mvc.perform(post(RETRY, id)).andExpect(status().isConflict());
        verifyNoInteractions(coverage, reindex);
    }

    private CatalogServiceReference service(boolean active) {
        return new CatalogServiceReference(id, "source-service", SourceProvider.GITHUB,
                "https://github.example/team/source-service", 1, "main", active);
    }
}
