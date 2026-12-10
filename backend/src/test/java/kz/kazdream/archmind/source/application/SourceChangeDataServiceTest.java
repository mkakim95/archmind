package kz.kazdream.archmind.source.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import kz.kazdream.archmind.source.application.port.out.SourceRepositoryClient;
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
    void readsTargetContentAtTheAfterCommitExceptForDeletedFiles() {
        SourceRepositoryClient client = mock(SourceRepositoryClient.class);
        when(client.provider()).thenReturn(SourceProvider.GITLAB);
        SourceChangeEvent event = event();
        when(client.getCommit(REPOSITORY, AFTER))
                .thenReturn(new SourceCommit(
                        AFTER,
                        Instant.parse("2026-07-21T09:59:00Z"),
                        Instant.parse("2026-07-21T10:00:00Z")));
        when(client.compare(REPOSITORY, BEFORE, AFTER))
                .thenReturn(List.of(
                        new SourceFileChange(SourceChangeType.ADDED, "src/New.java", "src/New.java"),
                        new SourceFileChange(SourceChangeType.MODIFIED, "src/App.java", "src/App.java"),
                        new SourceFileChange(SourceChangeType.DELETED, "src/Old.java", "src/Old.java"),
                        new SourceFileChange(SourceChangeType.RENAMED, "src/A.java", "src/B.java")));
        when(client.readFile(REPOSITORY, "src/New.java", AFTER)).thenReturn("class New {}");
        when(client.readFile(REPOSITORY, "src/App.java", AFTER)).thenReturn("class App {}");
        when(client.readFile(REPOSITORY, "src/B.java", AFTER)).thenReturn("class B {}");

        var result = new SourceChangeDataService(new SourceRepositoryClients(List.of(client)))
                .load(event);

        assertThat(result.event()).isEqualTo(event);
        assertThat(result.targetCommit().sha()).isEqualTo(AFTER);
        assertThat(result.files()).extracting(file -> file.change().type())
                .containsExactly(
                        SourceChangeType.ADDED,
                        SourceChangeType.MODIFIED,
                        SourceChangeType.DELETED,
                        SourceChangeType.RENAMED);
        assertThat(result.files().get(2).content()).isNull();
        assertThat(result.files().get(3).change().oldPath()).isEqualTo("src/A.java");
        assertThat(result.files().get(3).change().newPath()).isEqualTo("src/B.java");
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
