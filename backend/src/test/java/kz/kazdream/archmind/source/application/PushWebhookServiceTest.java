package kz.kazdream.archmind.source.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import kz.kazdream.archmind.source.application.port.out.ActiveSourceRepositoryLookup;
import kz.kazdream.archmind.source.application.port.out.ActiveSourceRepositoryLookup.ActiveSourceRepository;
import kz.kazdream.archmind.source.application.port.out.SourceChangeEventSink;
import kz.kazdream.archmind.source.domain.SourceChangeEvent;
import kz.kazdream.archmind.source.domain.SourceDeliveryContext;
import kz.kazdream.archmind.source.domain.SourceProvider;
import kz.kazdream.archmind.source.infrastructure.gitea.GiteaPushEventParser;
import kz.kazdream.archmind.source.infrastructure.github.GitHubPushEventParser;
import kz.kazdream.archmind.source.infrastructure.gitlab.GitLabPushEventParser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class PushWebhookServiceTest {

    private static final UUID SERVICE_ID = UUID.fromString("10000000-0000-0000-0000-000000000001");
    private static final String BEFORE = "a".repeat(40);
    private static final String AFTER = "b".repeat(40);

    private ActiveSourceRepositoryLookup repositories;
    private List<SourceChangeEvent> accepted;
    private PushWebhookService service;

    @BeforeEach
    void setUp() {
        repositories = mock(ActiveSourceRepositoryLookup.class);
        accepted = new ArrayList<>();
        SourceChangeEventSink sink = accepted::add;
        ObjectMapper objectMapper = new ObjectMapper();
        service = new PushWebhookService(
                List.of(
                        new GitLabPushEventParser(objectMapper),
                        new GitHubPushEventParser(objectMapper),
                        new GiteaPushEventParser(objectMapper)),
                repositories,
                sink,
                Clock.fixed(Instant.parse("2026-07-21T12:00:00Z"), ZoneOffset.UTC));
    }

    @Test
    void normalizesAValidPushAndPreservesStableIdentityAcrossDuplicateDeliveries() {
        when(repositories.findActiveRepository(SourceProvider.GITLAB, 101, "main"))
                .thenReturn(Optional.of(reference(SourceProvider.GITLAB)));

        PushWebhookResult first = service.receive(
                SourceProvider.GITLAB,
                "Push Hook",
                new SourceDeliveryContext("delivery-1", "event-1"),
                gitLabPayload(101, "main", BEFORE.toUpperCase(), AFTER.toUpperCase()));
        PushWebhookResult duplicate = service.receive(
                SourceProvider.GITLAB,
                "Push Hook",
                new SourceDeliveryContext("delivery-2", "event-2"),
                gitLabPayload(101, "main", BEFORE, AFTER));

        assertThat(first.status()).isEqualTo(PushWebhookResult.Status.ACCEPTED);
        assertThat(duplicate.stableIdentity()).isEqualTo(first.stableIdentity());
        assertThat(accepted).hasSize(2);
        SourceChangeEvent event = accepted.getFirst();
        assertThat(event.serviceId()).isEqualTo(SERVICE_ID);
        assertThat(event.provider()).isEqualTo(SourceProvider.GITLAB);
        assertThat(event.projectId()).isEqualTo(101);
        assertThat(event.branch()).isEqualTo("main");
        assertThat(event.beforeSha()).isEqualTo(BEFORE);
        assertThat(event.afterSha()).isEqualTo(AFTER);
        assertThat(event.stableIdentity()).isEqualTo("gitlab:101:main:" + AFTER);
        assertThat(event.receivedAt()).isEqualTo(Instant.parse("2026-07-21T12:00:00Z"));
        assertThat(accepted.get(1).delivery().webhookId()).isEqualTo("delivery-2");
    }

    @Test
    void acceptsGitHubPushesAgainstTheirOwnCatalogEntries() {
        when(repositories.findActiveRepository(SourceProvider.GITHUB, 42, "main"))
                .thenReturn(Optional.of(reference(SourceProvider.GITHUB)));

        PushWebhookResult result = service.receive(
                SourceProvider.GITHUB,
                "push",
                new SourceDeliveryContext("hook-1", "delivery-1"),
                gitHubPayload(42, "refs/heads/main", BEFORE, AFTER, false));

        assertThat(result.status()).isEqualTo(PushWebhookResult.Status.ACCEPTED);
        SourceChangeEvent event = accepted.getFirst();
        assertThat(event.provider()).isEqualTo(SourceProvider.GITHUB);
        assertThat(event.stableIdentity()).isEqualTo("github:42:main:" + AFTER);
        assertThat(event.repositoryUrl()).isEqualTo("https://github.com/acme/orders.git");
    }

    @Test
    void acceptsGiteaPushesAndIgnoresNonIndexableGiteaDeliveries() {
        when(repositories.findActiveRepository(SourceProvider.GITEA, 77, "main"))
                .thenReturn(Optional.of(reference(SourceProvider.GITEA)));

        PushWebhookResult result = service.receive(
                SourceProvider.GITEA,
                "push",
                new SourceDeliveryContext("hook-9", "delivery-9"),
                gitHubPayload(77, "refs/heads/main", BEFORE, AFTER, false));

        assertThat(result.status()).isEqualTo(PushWebhookResult.Status.ACCEPTED);
        SourceChangeEvent event = accepted.getFirst();
        assertThat(event.provider()).isEqualTo(SourceProvider.GITEA);
        assertThat(event.stableIdentity()).isEqualTo("gitea:77:main:" + AFTER);
        assertThat(event.repositoryUrl()).isEqualTo("https://gitea.example.com/acme/orders.git");

        assertThat(service
                        .receive(
                                SourceProvider.GITEA,
                                "ping",
                                new SourceDeliveryContext(null, null),
                                "{}")
                        .reason())
                .isEqualTo("NO_INDEXABLE_CHANGE");
        assertThat(service
                        .receive(
                                SourceProvider.GITEA,
                                "push",
                                new SourceDeliveryContext(null, null),
                                gitHubPayload(77, "refs/tags/v1.0.0", BEFORE, AFTER, false))
                        .status())
                .isEqualTo(PushWebhookResult.Status.IGNORED);
        assertThat(service
                        .receive(
                                SourceProvider.GITEA,
                                "push",
                                new SourceDeliveryContext(null, null),
                                gitHubPayload(77, "refs/heads/main", BEFORE, "0".repeat(40), false))
                        .status())
                .isEqualTo(PushWebhookResult.Status.IGNORED);
        assertThatThrownBy(() -> service.receive(
                        SourceProvider.GITEA,
                        "pull_request",
                        new SourceDeliveryContext(null, null),
                        gitHubPayload(77, "refs/heads/main", BEFORE, AFTER, false)))
                .isInstanceOf(PushWebhookException.class)
                .extracting("code")
                .isEqualTo("UNSUPPORTED_EVENT_TYPE");
    }

    @Test
    void ignoresGitHubDeliveriesWithoutIndexableBranchChanges() {
        assertThat(service
                        .receive(
                                SourceProvider.GITHUB,
                                "ping",
                                new SourceDeliveryContext(null, null),
                                "{\"zen\": \"Design for failure.\"}")
                        .reason())
                .isEqualTo("NO_INDEXABLE_CHANGE");
        assertThat(service
                        .receive(
                                SourceProvider.GITHUB,
                                "push",
                                new SourceDeliveryContext(null, null),
                                gitHubPayload(42, "refs/tags/v1.0.0", BEFORE, AFTER, false))
                        .status())
                .isEqualTo(PushWebhookResult.Status.IGNORED);
        assertThat(service
                        .receive(
                                SourceProvider.GITHUB,
                                "push",
                                new SourceDeliveryContext(null, null),
                                gitHubPayload(42, "refs/heads/main", BEFORE, "0".repeat(40), true))
                        .status())
                .isEqualTo(PushWebhookResult.Status.IGNORED);

        assertThat(accepted).isEmpty();
        verify(repositories, never()).findActiveRepository(any(), anyLong(), anyString());
    }

    @Test
    void mapsANewBranchZeroBeforeShaToAnExplicitFullDiffBoundary() {
        when(repositories.findActiveRepository(SourceProvider.GITLAB, 101, "main"))
                .thenReturn(Optional.of(reference(SourceProvider.GITLAB)));

        service.receive(
                SourceProvider.GITLAB,
                "Push Hook",
                new SourceDeliveryContext(null, null),
                gitLabPayload(101, "main", "0".repeat(40), AFTER));

        assertThat(accepted.getFirst().beforeSha()).isNull();
    }

    @Test
    void ignoresUnknownProjectsInactiveServicesAndWrongBranches() {
        when(repositories.findActiveRepository(any(), anyLong(), anyString())).thenReturn(Optional.empty());

        assertThat(service.receive(
                                SourceProvider.GITLAB,
                                "Push Hook",
                                new SourceDeliveryContext(null, null),
                                gitLabPayload(999, "main", BEFORE, AFTER))
                        .reason())
                .isEqualTo("NO_ACTIVE_INDEXED_CATALOG_MATCH");
        assertThat(service.receive(
                                SourceProvider.GITLAB,
                                "Push Hook",
                                new SourceDeliveryContext(null, null),
                                gitLabPayload(101, "develop", BEFORE, AFTER))
                        .status())
                .isEqualTo(PushWebhookResult.Status.IGNORED);
        assertThat(service.receive(
                                SourceProvider.GITLAB,
                                "Push Hook",
                                new SourceDeliveryContext(null, null),
                                gitLabPayload(101, "main", BEFORE, AFTER))
                        .status())
                .isEqualTo(PushWebhookResult.Status.IGNORED);

        assertThat(accepted).isEmpty();
    }

    @Test
    void rejectsMalformedAndUnverifiablePushesWithoutPublishing() {
        assertThatThrownBy(() -> service.receive(
                        SourceProvider.GITLAB,
                        "Push Hook",
                        new SourceDeliveryContext(null, null),
                        "not-json"))
                .isInstanceOf(PushWebhookException.class)
                .extracting("code")
                .isEqualTo("MALFORMED_PUSH_EVENT");

        assertThatThrownBy(() -> service.receive(
                        SourceProvider.GITLAB,
                        "Push Hook",
                        new SourceDeliveryContext(null, null),
                        gitLabPayload(101, "main", BEFORE, "not-a-sha")))
                .isInstanceOf(PushWebhookException.class)
                .extracting("code")
                .isEqualTo("MALFORMED_PUSH_EVENT");

        verify(repositories, never()).findActiveRepository(any(), anyLong(), anyString());
        assertThat(accepted).isEmpty();
    }

    @Test
    void rejectsEventTypesTheProviderAdapterDoesNotUnderstand() {
        assertThatThrownBy(() -> service.receive(
                        SourceProvider.GITHUB,
                        "pull_request",
                        new SourceDeliveryContext(null, null),
                        gitHubPayload(42, "refs/heads/main", BEFORE, AFTER, false)))
                .isInstanceOf(PushWebhookException.class)
                .extracting("code")
                .isEqualTo("UNSUPPORTED_EVENT_TYPE");
        verify(repositories, never()).findActiveRepository(any(), anyLong(), eq("main"));
    }

    private static ActiveSourceRepository reference(SourceProvider provider) {
        return switch (provider) {
            case GITHUB -> new ActiveSourceRepository(SERVICE_ID, "https://github.com/acme/orders.git");
            case GITEA -> new ActiveSourceRepository(SERVICE_ID, "https://gitea.example.com/acme/orders.git");
            case GITLAB -> new ActiveSourceRepository(SERVICE_ID, "https://gitlab.example.com/team/orders.git");
        };
    }

    private static String gitLabPayload(long projectId, String branch, String before, String after) {
        return """
                {
                  "object_kind": "push",
                  "project": {"id": %d},
                  "ref": "refs/heads/%s",
                  "before": "%s",
                  "after": "%s"
                }
                """.formatted(projectId, branch, before, after);
    }

    private static String gitHubPayload(
            long repositoryId, String ref, String before, String after, boolean deleted) {
        return """
                {
                  "ref": "%s",
                  "before": "%s",
                  "after": "%s",
                  "deleted": %b,
                  "repository": {"id": %d, "full_name": "acme/orders"}
                }
                """.formatted(ref, before, after, deleted, repositoryId);
    }
}
