package kz.kazdream.archmind.source.infrastructure.gitea;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.net.SocketTimeoutException;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import kz.kazdream.archmind.source.application.RepositoryDiscoveryClients;
import kz.kazdream.archmind.source.application.port.out.RepositoryDiscoveryClient;
import kz.kazdream.archmind.source.application.port.out.SourceClientException;
import kz.kazdream.archmind.source.application.port.out.SourceFailureType;
import kz.kazdream.archmind.source.domain.SourceProvider;
import kz.kazdream.archmind.source.infrastructure.ProviderRequestBudget;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class GiteaOrganizationDiscoveryTest {
    private final java.time.Clock clock = org.mockito.Mockito.mock(java.time.Clock.class);
    private final ProviderRequestBudget budget = new ProviderRequestBudget(
            clock, 4, 1000, java.time.Duration.ofSeconds(2));

    private static final String BASE_URL = "https://gitea.example.com/api/v1";
    private static final String REPOSITORY = """
            [{"id":41,"full_name":"platform/source-service","default_branch":"main",
              "clone_url":"https://gitea.example.com/platform/source-service.git",
              "archived":false,"empty":false,"fork":false}]
            """;
    private MockRestServiceServer server;
    private RepositoryDiscoveryClient client;

    @BeforeEach
    void setUp() {
        org.mockito.Mockito.when(clock.instant()).thenReturn(java.time.Instant.EPOCH);
        RestClient.Builder builder = RestClient.builder()
                .baseUrl(BASE_URL)
                .defaultHeader(HttpHeaders.AUTHORIZATION, "token external-gitea-token");
        server = MockRestServiceServer.bindTo(builder).build();
        client = new GiteaOrganizationDiscovery(builder.build(), URI.create(BASE_URL), budget);
    }

    @Test
    void advancesEvenAfterShortPageUntilEmptyWithoutHeaders() {
        server.expect(requestTo(BASE_URL + "/orgs/platform/repos?page=1&limit=50"))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "token external-gitea-token"))
                .andRespond(withSuccess(REPOSITORY, MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE_URL + "/orgs/platform/repos?page=2&limit=50"))
                .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));
        var first = client.list("platform", null, 50);
        assertThat(first.items().getFirst().projectId()).isEqualTo(41L);
        assertThat(first.nextCursor()).isEqualTo("2");
        assertThat(client.list("platform", first.nextCursor(), 50).nextCursor()).isNull();
        server.verify();
    }

    @ParameterizedTest
    @ValueSource(strings = {"<?page=3>; rel=\"last\"", "<?page=1>; rel=\"last\", <?page=2>; rel=\"next\""})
    void rejectsLastPageContradictingPresenceOrAbsenceOfNext(String links) {
        server.expect(requestTo(BASE_URL + "/orgs/platform/repos?page=1&limit=50"))
                .andRespond(withSuccess(REPOSITORY, MediaType.APPLICATION_JSON).header("Link", links));
        assertFailure(SourceFailureType.MALFORMED_RESPONSE);
        server.verify();
    }

    @Test
    void unrelatedLinksStillRequireAnEmptyPage() {
        String unrelated = "<https://other.example/docs>; rel=\"help\"";
        server.expect(requestTo(BASE_URL + "/orgs/platform/repos?page=1&limit=50"))
                .andRespond(withSuccess(REPOSITORY, MediaType.APPLICATION_JSON).header("Link", unrelated));
        server.expect(requestTo(BASE_URL + "/orgs/platform/repos?page=2&limit=50"))
                .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON).header("Link", unrelated));
        var first = client.list("platform", null, 50);
        assertThat(first.nextCursor()).isEqualTo("2");
        assertThat(client.list("platform", first.nextCursor(), 50).nextCursor()).isNull();
        server.verify();
    }

    @Test
    void respectsServerCapWithoutFollowingOtherOrigins() {
        server.expect(requestTo(BASE_URL + "/orgs/platform/repos?page=1&limit=50"))
                .andRespond(withSuccess(REPOSITORY, MediaType.APPLICATION_JSON)
                        .header("X-Total-Count", "2")
                        .header("Link", "<https://other.example/path?page=2&limit=1>; rel=\"next\""));
        server.expect(requestTo(BASE_URL + "/orgs/platform/repos?page=2&limit=50"))
                .andRespond(withSuccess(REPOSITORY.replace("41", "42").replace("source-", "consumer-"),
                        MediaType.APPLICATION_JSON)
                        .header("X-Total-Count", "2")
                        .header("Link", "<?page=1>; rel=\"prev\", <?page=1>; rel=\"first\""));
        var first = client.list(" Platform ", null, 50);
        assertThat(first.totalCount()).isEqualTo(2L);
        var second = client.list("platform", first.nextCursor(), 50);
        assertThat(second.items().getFirst().projectId()).isEqualTo(42L);
        assertThat(second.nextCursor()).isNull();
        server.verify();
    }

    @Test
    void refreshChecksIdentityAtThePinnedRepositoryPath() {
        String row = REPOSITORY.strip().substring(1, REPOSITORY.strip().length() - 1);
        var entry = new RepositoryDiscoveryClient.Entry(41L, "platform/source-service",
                "https://gitea.example.com/platform/source-service.git", "main", false, false, false);
        for (String body : List.of(row, row.replace("41", "42"))) {
            server.expect(requestTo(BASE_URL + "/repos/platform/source-service"))
                    .andRespond(withSuccess(body, MediaType.APPLICATION_JSON));
        }
        assertThat(client.refresh(entry)).isEqualTo(entry);
        assertThatThrownBy(() -> client.refresh(entry)).isInstanceOf(SourceClientException.class);
        server.verify();
    }

    @Test
    void preservesIdentityAndUnknownBranchOnRename() {
        String renamed = REPOSITORY.replace("source-", "consumer-").replace("\"default_branch\":\"main\",", "");
        server.expect(requestTo(BASE_URL + "/orgs/platform/repos?page=1&limit=50"))
                .andRespond(withSuccess(renamed, MediaType.APPLICATION_JSON).header("X-Total-Count", "1"));
        var page = client.list("platform", null, 50);
        assertThat(page.items().getFirst()).isEqualTo(new RepositoryDiscoveryClient.Entry(41L,
                "platform/consumer-service", "https://gitea.example.com/platform/consumer-service.git",
                null, false, false, false));
        assertThat(page.nextCursor()).isNull();
    }

    @Test
    void rejectsMalformedInventoryWithoutLeakingBody() {
        var responses = List.of("invalid secret", "{}", "[null]", REPOSITORY.replace("41", "0"),
                REPOSITORY.replace("41", "2.5"), REPOSITORY.replace("41", "9223372036854775808"),
                REPOSITORY.replace("platform/", "wrong/"), REPOSITORY.replace("gitea.", "other."),
                REPOSITORY.replace("https://", "https://user:secret@"), REPOSITORY.replace(".git\"", ".git?secret\""),
                REPOSITORY.replace("false", "null"), REPOSITORY.replace("source-service.git", "other.git"),
                REPOSITORY.replace("]", ",") + REPOSITORY.substring(1));
        responses.forEach(body -> server.expect(requestTo(BASE_URL + "/orgs/platform/repos?page=1&limit=50"))
                .andRespond(withSuccess(body, MediaType.APPLICATION_JSON)));
        responses.forEach(body -> assertFailure(SourceFailureType.MALFORMED_RESPONSE));
        server.verify();
    }

    @Test
    void rejectsRepeatedSkippedOrContradictoryPages() {
        for (String target : List.of("1", "3", "2&page=2")) {
            server.expect(requestTo(BASE_URL + "/orgs/platform/repos?page=1&limit=50"))
                    .andRespond(withSuccess(REPOSITORY, MediaType.APPLICATION_JSON)
                            .header("Link", "<?page=" + target + ">; rel=\"next\""));
        }
        for (String count : List.of("0", "-1", "invalid")) {
            server.expect(requestTo(BASE_URL + "/orgs/platform/repos?page=1&limit=50"))
                    .andRespond(withSuccess(REPOSITORY, MediaType.APPLICATION_JSON).header("X-Total-Count", count));
        }
        for (int i = 0; i < 6; i++) {
            assertFailure(SourceFailureType.MALFORMED_RESPONSE);
        }
        server.verify();
    }

    @Test
    void classifiesProviderFailuresWithoutExposingSecrets() {
        for (var status : List.of(HttpStatus.UNAUTHORIZED, HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND,
                HttpStatus.INTERNAL_SERVER_ERROR, HttpStatus.TOO_MANY_REQUESTS)) {
            server.expect(requestTo(BASE_URL + "/orgs/platform/repos?page=1&limit=50"))
                    .andRespond(withStatus(status).body("secret").header("Retry-After", "15"));
        }
        server.expect(requestTo(BASE_URL + "/orgs/platform/repos?page=1&limit=50"))
                .andRespond(withException(new SocketTimeoutException("secret")));
        assertFailure(SourceFailureType.ACCESS_DENIED);
        assertFailure(SourceFailureType.ACCESS_DENIED);
        assertFailure(SourceFailureType.PROJECT_NOT_FOUND);
        assertThat(assertFailure(SourceFailureType.TRANSIENT_FAILURE).retryAfter()).isEqualTo(Duration.ofSeconds(15));
        assertFailure(SourceFailureType.ADMISSION_DELAY);
        org.mockito.Mockito.when(clock.instant()).thenReturn(java.time.Instant.EPOCH.plusSeconds(15));
        assertThat(assertFailure(SourceFailureType.RATE_LIMITED).retryAfter()).isEqualTo(Duration.ofSeconds(15));
        assertFailure(SourceFailureType.ADMISSION_DELAY);
        org.mockito.Mockito.when(clock.instant()).thenReturn(java.time.Instant.EPOCH.plusSeconds(30));
        assertFailure(SourceFailureType.TRANSIENT_FAILURE);
        server.verify();
    }

    private SourceClientException assertFailure(SourceFailureType type) {
        var failure = org.assertj.core.api.Assertions.catchThrowableOfType(
                SourceClientException.class, () -> client.list("platform", null, 50));
        assertThat(failure).hasNoCause().hasMessageNotContaining("secret").hasMessageNotContaining("external-gitea-token");
        assertThat(failure.failureType()).isEqualTo(type);
        return failure;
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "..", "a/b", "%2f", "a?b", "user@host"})
    void validatesNamespaceBeforeRequest(String namespace) {
        assertThatThrownBy(() -> client.list(namespace, null, 50)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void validatesPagingAndRejectsUnsupportedProviders() {
        for (String cursor : List.of("0", "-1", "1&x=2", "2147483647")) {
            assertThatThrownBy(() -> client.list("platform", cursor, 50)).isInstanceOf(IllegalArgumentException.class);
        }
        for (int limit : List.of(0, 101)) {
            assertThatThrownBy(() -> client.list("platform", null, limit)).isInstanceOf(IllegalArgumentException.class);
        }
        var clients = new RepositoryDiscoveryClients(List.of(client));
        assertThat(clients.forProvider(SourceProvider.GITEA)).isSameAs(client);
        for (var provider : List.of(SourceProvider.GITHUB, SourceProvider.GITLAB)) {
            assertThatThrownBy(() -> clients.forProvider(provider))
                    .isInstanceOfSatisfying(SourceClientException.class,
                            e -> assertThat(e.failureType()).isEqualTo(SourceFailureType.PROVIDER_UNAVAILABLE));
        }
    }
}
