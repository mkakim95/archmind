package kz.kazdream.archmind.servicecatalog.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import kz.kazdream.archmind.servicecatalog.application.port.in.CatalogLookup;
import kz.kazdream.archmind.servicecatalog.application.port.out.BranchIndexingPort;
import kz.kazdream.archmind.servicecatalog.infrastructure.persistence.JdbcImportStore;
import kz.kazdream.archmind.source.application.port.out.SourceClientException;
import kz.kazdream.archmind.source.application.port.out.SourceFailureType;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.junit.jupiter.api.Test;

class BranchReconciliationServiceTest {
    @Test
    void accessLossRecordsOnlyTheFailureCodeAndKeepsConfiguredBranch() {
        var store = mock(JdbcImportStore.class);
        var catalog = mock(CatalogLookup.class);
        var indexing = mock(BranchIndexingPort.class);
        var id = UUID.randomUUID();
        var service = new CatalogServiceReference(id, "source-service", SourceProvider.GITHUB,
                "https://example.org/team/source-service.git", 22L, "custom", true);
        var check = new JdbcImportStore.BranchCheck(id, Instant.now());
        when(store.nextBranch(900)).thenReturn(Optional.of(check));
        when(catalog.findService(id)).thenReturn(Optional.of(service));
        doThrow(new SourceClientException(SourceFailureType.ACCESS_DENIED, "private"))
                .when(indexing).reconcile(service);
        assertThat(new BranchReconciliationService(store, catalog, indexing).runOne(900)).isTrue();
        verify(store).branchFailure(check, "ACCESS_DENIED");
        verify(catalog).findService(id);
        verifyNoMoreInteractions(catalog);
    }
}
