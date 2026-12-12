package kz.kazdream.archmind.source.infrastructure.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.queryParam;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.net.SocketTimeoutException;
import java.time.Duration;
import java.time.Instant;
import kz.kazdream.archmind.source.application.port.out.SourceClientException;
import kz.kazdream.archmind.source.application.port.out.SourceFailureType;
import kz.kazdream.archmind.source.domain.RepositoryCoordinates;
import kz.kazdream.archmind.source.domain.SourceChangeType;
import kz.kazdream.archmind.source.domain.SourceProvider;
import kz.kazdream.archmind.source.infrastructure.ProviderRequestBudget;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class RestClientGitHubClientTest {
    private final ProviderRequestBudget budget = new ProviderRequestBudget(
            java.time.Clock.systemUTC(), 4, 1000, java.time.Duration.ofSeconds(2));

    private static final String BASE_URL = "https://api.github.com";
    private static final String BEFORE = "a".repeat(40);
    private static final String AFTER = "b".repeat(40);
    private static final RepositoryCoordinates ORDERS = new RepositoryCoordinates(
            SourceProvider.GITHUB, 42, "https://github.com/acme/orders.git");

    private MockRestServiceServer server;
    private RestClientGitHubClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder()
                .baseUrl(BASE_URL)
                .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer external-api-token");
        server = MockRestServiceServer.bindTo(builder).build();
        client = new RestClientGitHubClient(builder.build(), java.net.URI.create(BASE_URL), budget);
    }

    @Test
    void requiresTheExactMergeBaseAndFallsBackAtTheComparisonFileLimit() {
        String response = """
                {"merge_base_commit":{"sha":"%s"},"files":[%s]}
                """;
        String file = """
                {"filename":"src/A.java","status":"modified"}
                """;
        String many = java.util.stream.IntStream.range(0, 300)
                .mapToObj(index -> file.replace("A.java", "A" + index + ".java"))
                .collect(java.util.stream.Collectors.joining(","));
        for (String body : new String[] {response.formatted(BEFORE, file),
                response.formatted(AFTER, file), response.formatted(BEFORE, many)}) {
            server.expect(requestTo(containsString("/compare/" + BEFORE + "..." + AFTER)))
                    .andRespond(withSuccess(body, MediaType.APPLICATION_JSON));
        }
        assertThat(client.compareWithCoverage(ORDERS, BEFORE, AFTER).complete()).isTrue();
        assertThat(client.compareWithCoverage(ORDERS, BEFORE, AFTER).complete()).isFalse();
        assertThat(client.compareWithCoverage(ORDERS, BEFORE, AFTER).complete()).isFalse();
        server.verify();
    }

    @Test
    void refusesATreeWithoutExplicitCoverage() {
        server.expect(requestTo(containsString("/git/trees/" + AFTER)))
                .andRespond(withSuccess("""
                        {"tree":[{"type":"blob","path":"A.java"}]}
                        """, MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client.listFiles(ORDERS, AFTER)).isInstanceOf(SourceClientException.class);
        server.verify();
    }

    @Test
    void readsRepositoryBranchAndCommitMetadataForTheConfiguredOwnerAndRepository() {
        server.expect(requestTo(BASE_URL + "/repos/acme/orders"))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer external-api-token"))
                .andRespond(withSuccess("""
                        {
                          "id": 42,
                          "html_url": "https://github.com/acme/orders",
                          "clone_url": "https://github.com/acme/orders.git",
                          "ssh_url": "git@github.com:acme/orders.git"
                        }
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE_URL + "/repos/acme/orders/branches/main"))
                .andRespond(withSuccess("""
                        {"name":"main","commit":{"sha":"%s"}}
                        """.formatted(AFTER), MediaType.APPLICATION_JSON));
        server.expect(requestTo(containsString("/repos/acme/orders/commits/" + AFTER)))
                .andRespond(withSuccess("""
                        {
                          "sha":"%s",
                          "commit":{
                            "author":{"date":"2026-07-21T09:59:00Z"},
                            "committer":{"date":"2026-07-21T10:00:00Z"}
                          }
                        }
                        """.formatted(AFTER), MediaType.APPLICATION_JSON));

        var project = client.getProject(ORDERS);
        var branch = client.getBranch(ORDERS, "main");
        var commit = client.getCommit(ORDERS, AFTER);

        assertThat(project.id()).isEqualTo(42);
        assertThat(project.webUrl()).isEqualTo("https://github.com/acme/orders");
        assertThat(project.sshRepositoryUrl()).isEqualTo("git@github.com:acme/orders.git");
        assertThat(branch.headCommitSha()).isEqualTo(AFTER);
        assertThat(commit.authoredAt()).isEqualTo(Instant.parse("2026-07-21T09:59:00Z"));
        assertThat(commit.committedAt()).isEqualTo(Instant.parse("2026-07-21T10:00:00Z"));
        server.verify();
    }

    @Test
    void mapsEveryCompareStatusToItsChangeTypeIncludingRenames() {
        server.expect(requestTo(containsString("/repos/acme/orders/compare/" + BEFORE + "..." + AFTER)))
                .andExpect(queryParam("page", "1"))
                .andRespond(withSuccess("""
                        {"files":[
                          {"filename":"src/New.java","status":"added"},
                          {"filename":"src/App.java","status":"modified"},
                          {"filename":"src/Old.java","status":"removed"},
                          {"filename":"src/B.java","previous_filename":"src/A.java","status":"renamed"}
                        ]}
                        """, MediaType.APPLICATION_JSON));

        var changes = client.compare(ORDERS, BEFORE, AFTER);

        assertThat(changes).extracting(change -> change.type())
                .containsExactly(
                        SourceChangeType.ADDED,
                        SourceChangeType.MODIFIED,
                        SourceChangeType.DELETED,
                        SourceChangeType.RENAMED);
        assertThat(changes.getLast().oldPath()).isEqualTo("src/A.java");
        assertThat(changes.getLast().newPath()).isEqualTo("src/B.java");
        server.verify();
    }

    @Test
    void readsTheFirstCommitOfANewBranchAndPinsFileReadsToTheTargetCommit() {
        server.expect(requestTo(containsString("/repos/acme/orders/commits/" + AFTER)))
                .andRespond(withSuccess("""
                        {
                          "sha":"%s",
                          "commit":{"committer":{"date":"2026-07-21T10:00:00Z"}},
                          "files":[{"filename":"src/App.java","status":"added"}]
                        }
                        """.formatted(AFTER), MediaType.APPLICATION_JSON));
        server.expect(requestTo(containsString("/repos/acme/orders/contents/src/App.java")))
                .andExpect(queryParam("ref", AFTER))
                .andExpect(header(HttpHeaders.ACCEPT, "application/vnd.github.raw+json"))
                .andRespond(withSuccess("class App {}", MediaType.TEXT_PLAIN));

        assertThat(client.compare(ORDERS, null, AFTER)).hasSize(1);
        assertThat(client.readFile(ORDERS, "src/App.java", AFTER)).isEqualTo("class App {}");
        server.verify();
    }

    @Test
    void enumeratesOnlyBlobsAndRefusesTruncatedTrees() {
        server.expect(requestTo(containsString("/repos/acme/orders/git/trees/" + AFTER)))
                .andExpect(queryParam("recursive", "1"))
                .andRespond(withSuccess("""
                        {"truncated": false, "tree":[
                          {"type":"tree","path":"src"},
                          {"type":"blob","path":"src/App.java"},
                          {"type":"blob","path":"pom.xml"}
                        ]}
                        """, MediaType.APPLICATION_JSON));

        assertThat(client.listFiles(ORDERS, AFTER)).containsExactly("src/App.java", "pom.xml");
        server.verify();

        server.reset();
        server.expect(requestTo(containsString("/repos/acme/orders/git/trees/" + AFTER)))
                .andRespond(withSuccess("""
                        {"truncated": true, "tree":[{"type":"blob","path":"src/App.java"}]}
                        """, MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.listFiles(ORDERS, AFTER))
                .isInstanceOfSatisfying(SourceClientException.class, exception ->
                        assertThat(exception.failureType())
                                .isEqualTo(SourceFailureType.MALFORMED_RESPONSE));
        server.verify();
    }

    @Test
    void serverFailureDoesNotTurnRemainingQuotaIntoACooldown() {
        server.expect(requestTo(BASE_URL + "/repos/acme/orders"))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR)
                        .header("X-RateLimit-Remaining", "42")
                        .header("X-RateLimit-Reset", Long.toString(Instant.now().plusSeconds(3600).getEpochSecond())));
        server.expect(requestTo(BASE_URL + "/repos/acme/orders"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));
        assertFailure(SourceFailureType.TRANSIENT_FAILURE, true, null);
        assertFailure(SourceFailureType.PROJECT_NOT_FOUND, false, null);
        server.verify();
    }

    @Test
    void rateLimitDefersSubsequentCallsWithoutSendingAnotherRequest() {
        server.expect(requestTo(BASE_URL + "/repos/acme/orders"))
                .andRespond(withStatus(HttpStatus.FORBIDDEN)
                        .header("X-RateLimit-Remaining", "0")
                        .header(HttpHeaders.RETRY_AFTER, "9"));
        assertFailure(SourceFailureType.RATE_LIMITED, true, Duration.ofSeconds(9));
        server.verify();
        assertThatThrownBy(() -> client.getProject(ORDERS))
                .isInstanceOfSatisfying(SourceClientException.class, failure ->
                        assertThat(failure.failureType()).isEqualTo(SourceFailureType.ADMISSION_DELAY));
    }

    @Test
    void classifiesDeniedAccessMissingProjectsAndTimeouts() {
        server.expect(requestTo(BASE_URL + "/repos/acme/orders"))
                .andRespond(withStatus(HttpStatus.FORBIDDEN).header("X-RateLimit-Remaining", "42"));
        assertFailure(SourceFailureType.ACCESS_DENIED, false, null);
        server.verify();

        server.reset();
        server.expect(requestTo(BASE_URL + "/repos/acme/orders"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));
        assertFailure(SourceFailureType.PROJECT_NOT_FOUND, false, null);
        server.verify();

        server.reset();
        server.expect(requestTo(BASE_URL + "/repos/acme/orders"))
                .andRespond(withException(new SocketTimeoutException("secret timeout detail")));
        assertFailure(SourceFailureType.TRANSIENT_FAILURE, true, null);
        server.verify();
    }

    @Test
    void rejectsRepositoryUrlsThatDoNotIdentifyOneOwnerAndRepository() {
        assertThatThrownBy(() -> client.getProject(RepositoryCoordinates.unresolved(
                        SourceProvider.GITHUB, "https://github.com/acme")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private void assertFailure(SourceFailureType type, boolean retryable, Duration retryAfter) {
        assertThatThrownBy(() -> client.getProject(ORDERS))
                .isInstanceOfSatisfying(SourceClientException.class, exception -> {
                    assertThat(exception.failureType()).isEqualTo(type);
                    assertThat(exception.retryable()).isEqualTo(retryable);
                    assertThat(exception.retryAfter()).isEqualTo(retryAfter);
                    assertThat(exception.getMessage()).doesNotContain("external-api-token");
                });
    }
}
