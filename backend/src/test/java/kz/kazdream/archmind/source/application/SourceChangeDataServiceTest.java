package kz.kazdream.archmind.source.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import kz.kazdream.archmind.source.application.port.out.SourceClientException;
import kz.kazdream.archmind.source.application.port.out.SourceFailureType;
import kz.kazdream.archmind.source.application.port.out.SourceRepositoryClient;
import kz.kazdream.archmind.source.application.port.out.SourceRepositoryClient.Comparison;
import kz.kazdream.archmind.source.domain.RepositoryCoordinates;
import kz.kazdream.archmind.source.domain.SourceChangeEvent;
import kz.kazdream.archmind.source.domain.SourceChangeType;
import kz.kazdream.archmind.source.domain.SourceCommit;
import kz.kazdream.archmind.source.domain.SourceDeliveryContext;
import kz.kazdream.archmind.source.domain.SourceFileChange;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.junit.jupiter.api.Test;

class SourceChangeDataServiceTest {

    private static final String BEFORE = "a".repeat(40);
    private static final String AFTER = "b".repeat(40);
    private static final RepositoryCoordinates REPOSITORY = new RepositoryCoordinates(
            SourceProvider.GITLAB, 101, "https://gitlab.example.com/team/orders.git");

    @Test
    void unavailablePredecessorRequiresSnapshotWhileRateLimitsStillRetry() {
        var client = mock(SourceRepositoryClient.class);
        when(client.provider()).thenReturn(SourceProvider.GITLAB);
        when(client.getCommit(REPOSITORY, AFTER)).thenReturn(new SourceCommit(AFTER, null, Instant.EPOCH));
        when(client.compareWithCoverage(REPOSITORY, BEFORE, AFTER))
                .thenThrow(new SourceClientException(SourceFailureType.INVALID_REQUEST, "unknown base"))
                .thenThrow(new SourceClientException(SourceFailureType.RATE_LIMITED, "try later"));
        var source = new SourceChangeDataService(new SourceRepositoryClients(List.of(client)));

        var partial = source.load(event());
        assertThat(partial.complete()).isFalse();
        assertThatThrownBy(() -> partial.content("src/A")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> source.load(event())).isInstanceOf(SourceClientException.class)
                .extracting("failureType").isEqualTo(SourceFailureType.RATE_LIMITED);
        verify(client, never()).readFile(any(), any(), any());
    }

    @Test
    void rejectsSnapshotsOfAnotherCommitAndRepeatedTreeEntries() {
        var client = mock(SourceRepositoryClient.class);
        when(client.provider()).thenReturn(SourceProvider.GITLAB);
        when(client.getCommit(REPOSITORY, AFTER)).thenReturn(
                new SourceCommit(BEFORE, null, Instant.EPOCH), new SourceCommit(AFTER, null, Instant.EPOCH));
        var source = new SourceChangeDataService(new SourceRepositoryClients(List.of(client)));

        assertThatThrownBy(() -> source.load(REPOSITORY, AFTER)).isInstanceOf(SourceClientException.class);
        verify(client, never()).listFiles(any(), any());
        when(client.listFiles(REPOSITORY, AFTER)).thenReturn(List.of("a", "a"));
        assertThatThrownBy(() -> source.load(REPOSITORY, AFTER)).isInstanceOf(SourceClientException.class);
        verify(client, never()).readFile(any(), any(), any());
    }

    @Test
    void readsTargetContentAtTheAfterCommitExceptForDeletedFiles() {
        SourceRepositoryClient client = mock(SourceRepositoryClient.class);
        when(client.provider()).thenReturn(SourceProvider.GITLAB);
        SourceChangeEvent event = event();
        when(client.getCommit(REPOSITORY, AFTER))
                .thenReturn(new SourceCommit(
                        AFTER,
                        Instant.parse("2026-07-21T09:59:00Z"),
                        Instant.parse("2026-07-21T10:00:00Z")));
        when(client.compareWithCoverage(REPOSITORY, BEFORE, AFTER))
                .thenReturn(new Comparison(List.of(
                        new SourceFileChange(SourceChangeType.ADDED, "src/New.java", "src/New.java"),
                        new SourceFileChange(SourceChangeType.MODIFIED, "src/App.java", "src/App.java"),
                        new SourceFileChange(SourceChangeType.DELETED, "src/Old.java", "src/Old.java"),
                        new SourceFileChange(SourceChangeType.RENAMED, "src/A.java", "src/B.java")), true));
        when(client.readFile(REPOSITORY, "src/B.java", AFTER)).thenReturn("class B {}");

        var result = new SourceChangeDataService(new SourceRepositoryClients(List.of(client)))
                .load(event);

        verify(client, never()).readFile(REPOSITORY, "src/New.java", AFTER);
        assertThat(result.event()).isEqualTo(event);
        assertThat(result.targetCommit().sha()).isEqualTo(AFTER);
        assertThat(result.complete()).isTrue();
        assertThat(result.changes()).extracting(SourceFileChange::type)
                .containsExactly(
                        SourceChangeType.ADDED,
                        SourceChangeType.MODIFIED,
                        SourceChangeType.DELETED,
                        SourceChangeType.RENAMED);
        assertThat(result.content("src/B.java")).isEqualTo("class B {}");
        assertThat(result.changes().get(3).oldPath()).isEqualTo("src/A.java");
        assertThat(result.changes().get(3).newPath()).isEqualTo("src/B.java");
        verify(client, never()).readFile(REPOSITORY, "src/Old.java", AFTER);
        verify(client).readFile(REPOSITORY, "src/B.java", AFTER);
    }

    private static SourceChangeEvent event() {
        return new SourceChangeEvent(
                UUID.fromString("10000000-0000-0000-0000-000000000001"),
                REPOSITORY,
                "main",
                BEFORE,
                AFTER,
                SourceChangeEvent.identity(REPOSITORY, "main", AFTER),
                new SourceDeliveryContext("delivery-1", "event-1"),
                Instant.parse("2026-07-21T10:00:00Z"));
    }
}
