package kz.kazdream.archmind.source.infrastructure.gitlab;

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

class RestClientGitLabClientTest {
    private final ProviderRequestBudget budget = new ProviderRequestBudget(
            java.time.Clock.systemUTC(), 4, 1000, java.time.Duration.ofSeconds(2));

    private static final String BASE_URL = "https://gitlab.example.com/api/v4";
    private static final String BEFORE = "a".repeat(40);
    private static final String AFTER = "b".repeat(40);
    private static final RepositoryCoordinates ORDERS = new RepositoryCoordinates(
            SourceProvider.GITLAB, 101, "https://gitlab.example.com/team/orders.git");

    private MockRestServiceServer server;
    private RestClientGitLabClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder()
                .baseUrl(BASE_URL)
                .defaultHeader("PRIVATE-TOKEN", "external-api-token");
        server = MockRestServiceServer.bindTo(builder).build();
        client = new RestClientGitLabClient(builder.build(), java.net.URI.create(BASE_URL), budget);
    }

    @Test
    void refusesSilentlyMissingTreePagesAndMalformedTreeEntries() {
        server.expect(requestTo(containsString("/repository/tree")))
                .andRespond(withSuccess("""
                        [{"type":"blob","path":"A.java"}]
                        """, MediaType.APPLICATION_JSON).header("X-Total-Pages", "2"));
        server.expect(requestTo(containsString("/repository/tree")))
                .andRespond(withSuccess("""
                        [{"path":"A.java"}]
                        """, MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client.listFiles(ORDERS, AFTER)).isInstanceOf(SourceClientException.class);
        assertThatThrownBy(() -> client.listFiles(ORDERS, AFTER)).isInstanceOf(SourceClientException.class);
        server.verify();
    }

    @Test
    void repeatedComparePageRequiresSnapshotInsteadOfLooping() {
        server.expect(requestTo(containsString("/repository/compare")))
                .andRespond(withSuccess("""
                        {"compare_timeout":false,"diffs":[{"old_path":"A","new_path":"A"}]}
                        """, MediaType.APPLICATION_JSON).header("X-Next-Page", "1"));
        assertThat(client.compareWithCoverage(ORDERS, BEFORE, AFTER).complete()).isFalse();
        server.verify();
    }

    @Test
    void marksTimedOutAndTruncatedStraightComparisonsIncomplete() {
        String response = """
                {"compare_timeout":%s,"diffs":[{"old_path":"src/A.java","new_path":"src/A.java","too_large":%s}]}
                """;
        for (String body : new String[] {response.formatted(false, false),
                response.formatted(true, false), response.formatted(false, true)}) {
            server.expect(requestTo(containsString("/repository/compare")))
                    .andExpect(queryParam("straight", "true"))
                    .andRespond(withSuccess(body, MediaType.APPLICATION_JSON));
        }
        assertThat(client.compareWithCoverage(ORDERS, BEFORE, AFTER).complete()).isTrue();
        assertThat(client.compareWithCoverage(ORDERS, BEFORE, AFTER).complete()).isFalse();
        assertThat(client.compareWithCoverage(ORDERS, BEFORE, AFTER).complete()).isFalse();
        server.verify();
    }

    @Test
    void refusesGapsInTreePagination() {
        server.expect(requestTo(containsString("/repository/tree")))
                .andRespond(withSuccess("""
                        [{"type":"blob","path":"A.java"}]
                        """, MediaType.APPLICATION_JSON).header("X-Next-Page", "3"));
        assertThatThrownBy(() -> client.listFiles(ORDERS, AFTER)).isInstanceOf(SourceClientException.class);
        server.verify();
    }

    @Test
    void readsProjectBranchAndCommitMetadataWithTheConfiguredToken() {
        server.expect(requestTo(BASE_URL + "/projects/team%2Forders"))
                .andExpect(header("PRIVATE-TOKEN", "external-api-token"))
                .andRespond(withSuccess("""
                        {
                          "id": 101,
                          "web_url": "https://gitlab.example.com/team/orders",
                          "http_url_to_repo": "https://gitlab.example.com/team/orders.git",
                          "ssh_url_to_repo": "git@gitlab.example.com:team/orders.git"
                        }
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo(containsString("/projects/101/repository/branches/")))
                .andRespond(withSuccess("""
                        {"name":"release/2.0","commit":{"id":"%s"}}
                        """.formatted(AFTER), MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE_URL + "/projects/101/repository/commits/" + AFTER))
                .andRespond(withSuccess("""
                        {
                          "id":"%s",
                          "authored_date":"2026-07-21T09:59:00Z",
                          "committed_date":"2026-07-21T10:00:00Z"
                        }
                        """.formatted(AFTER), MediaType.APPLICATION_JSON));

        var project = client.getProject(ORDERS);
        var branch = client.getBranch(ORDERS, "release/2.0");
        var commit = client.getCommit(ORDERS, AFTER);

        assertThat(project.id()).isEqualTo(101);
        assertThat(project.webUrl()).isEqualTo("https://gitlab.example.com/team/orders");
        assertThat(branch.name()).isEqualTo("release/2.0");
        assertThat(branch.headCommitSha()).isEqualTo(AFTER);
        assertThat(commit.sha()).isEqualTo(AFTER);
        assertThat(commit.committedAt()).isEqualTo(Instant.parse("2026-07-21T10:00:00Z"));
        server.verify();
    }

    @Test
    void resolvesProjectsFromTheRepositoryUrlBeforeTheProjectIdIsKnown() {
        server.expect(requestTo(BASE_URL + "/projects/team%2Fsubgroup%2Forders"))
                .andRespond(withSuccess("""
                        {
                          "id": 777,
                          "web_url": "https://gitlab.example.com/team/subgroup/orders",
                          "http_url_to_repo": "https://gitlab.example.com/team/subgroup/orders.git",
                          "ssh_url_to_repo": "git@gitlab.example.com:team/subgroup/orders.git"
                        }
                        """, MediaType.APPLICATION_JSON));

        var project = client.getProject(RepositoryCoordinates.unresolved(
                SourceProvider.GITLAB, "https://gitlab.example.com/team/subgroup/orders.git"));

        assertThat(project.id()).isEqualTo(777);
        server.verify();
    }

    @Test
    void preservesAllChangeTypesAndPaginatesCompareResponses() {
        server.expect(requestTo(containsString("/projects/101/repository/compare")))
                .andExpect(queryParam("from", BEFORE))
                .andExpect(queryParam("to", AFTER))
                .andExpect(queryParam("straight", "true"))
                .andExpect(queryParam("page", "1"))
                .andRespond(withSuccess("""
                        {"diffs":[
                          {"old_path":"src/New.java","new_path":"src/New.java","new_file":true},
                          {"old_path":"src/App.java","new_path":"src/App.java"}
                        ]}
                        """, MediaType.APPLICATION_JSON).header("X-Next-Page", "2"));
        server.expect(requestTo(containsString("/projects/101/repository/compare")))
                .andExpect(queryParam("page", "2"))
                .andRespond(withSuccess("""
                        {"diffs":[
                          {"old_path":"src/Old.java","new_path":"src/Old.java","deleted_file":true},
                          {"old_path":"src/A.java","new_path":"src/B.java","renamed_file":true}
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
    void usesCommitDiffForANewBranchAndPinsFileReadsToTheTargetCommit() {
        server.expect(requestTo(containsString("/projects/101/repository/commits/" + AFTER + "/diff")))
                .andExpect(queryParam("page", "1"))
                .andRespond(withSuccess("""
                        [{"old_path":"src/App.java","new_path":"src/App.java","new_file":true}]
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo(containsString("/projects/101/repository/files/")))
                .andExpect(queryParam("ref", AFTER))
                .andRespond(withSuccess("class App {}", MediaType.TEXT_PLAIN));

        assertThat(client.compare(ORDERS, null, AFTER)).hasSize(1);
        assertThat(client.readFile(ORDERS, "src/App.java", AFTER)).isEqualTo("class App {}");
        server.verify();
    }

    @Test
    void enumeratesOnlyRepositoryBlobsAtThePinnedCommit() {
        server.expect(requestTo(containsString("/projects/101/repository/tree")))
                .andExpect(queryParam("ref", AFTER))
                .andExpect(queryParam("recursive", "true"))
                .andExpect(queryParam("page", "1"))
                .andRespond(withSuccess("""
                        [
                          {"type":"tree","path":"src"},
                          {"type":"blob","path":"src/App.java"}
                        ]
                        """, MediaType.APPLICATION_JSON).header("X-Next-Page", "2"));
        server.expect(requestTo(containsString("/projects/101/repository/tree")))
                .andExpect(queryParam("page", "2"))
                .andRespond(withSuccess("""
                        [{"type":"blob","path":"pom.xml"}]
                        """, MediaType.APPLICATION_JSON));

        assertThat(client.listFiles(ORDERS, AFTER))
                .containsExactly("src/App.java", "pom.xml");
        server.verify();
    }

    @Test
    void rateLimitDefersSubsequentCallsWithoutSendingAnotherRequest() {
        server.expect(requestTo(BASE_URL + "/projects/team%2Forders"))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS)
                        .header(HttpHeaders.RETRY_AFTER, "7"));
        assertFailure(SourceFailureType.RATE_LIMITED, true, Duration.ofSeconds(7));
        server.verify();
        assertThatThrownBy(() -> client.getProject(ORDERS))
                .isInstanceOfSatisfying(SourceClientException.class, failure ->
                        assertThat(failure.failureType()).isEqualTo(SourceFailureType.ADMISSION_DELAY));
    }

    @Test
    void classifiesAuthenticationServerAndTimeoutFailures() {
        server.expect(requestTo(BASE_URL + "/projects/team%2Forders"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED));
        assertFailure(SourceFailureType.ACCESS_DENIED, false, null);
        server.verify();

        server.reset();
        server.expect(requestTo(BASE_URL + "/projects/team%2Forders"))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        assertFailure(SourceFailureType.TRANSIENT_FAILURE, true, null);
        server.verify();

        server.reset();
        server.expect(requestTo(BASE_URL + "/projects/team%2Forders"))
                .andRespond(withException(new SocketTimeoutException("secret timeout detail")));
        assertFailure(SourceFailureType.TRANSIENT_FAILURE, true, null);
        server.verify();
    }

    @Test
    void distinguishesMissingProjectsBranchesAndFiles() {
        server.expect(requestTo(BASE_URL + "/projects/team%2Forders"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));
        assertFailure(SourceFailureType.PROJECT_NOT_FOUND, false, null);
        server.verify();

        server.reset();
        server.expect(requestTo(containsString("/projects/101/repository/branches/")))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));
        assertThatThrownBy(() -> client.getBranch(ORDERS, "missing"))
                .isInstanceOfSatisfying(SourceClientException.class, exception ->
                        assertThat(exception.failureType()).isEqualTo(SourceFailureType.BRANCH_NOT_FOUND));
        server.verify();

        server.reset();
        server.expect(requestTo(containsString("/projects/101/repository/files/")))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));
        assertThatThrownBy(() -> client.readFile(ORDERS, "missing.java", AFTER))
                .isInstanceOfSatisfying(SourceClientException.class, exception ->
                        assertThat(exception.failureType()).isEqualTo(SourceFailureType.FILE_NOT_FOUND));
        server.verify();
    }

    private void assertFailure(
            SourceFailureType type,
            boolean retryable,
            Duration retryAfter) {
        assertThatThrownBy(() -> client.getProject(ORDERS))
                .isInstanceOfSatisfying(SourceClientException.class, exception -> {
                    assertThat(exception.failureType()).isEqualTo(type);
                    assertThat(exception.retryable()).isEqualTo(retryable);
                    assertThat(exception.retryAfter()).isEqualTo(retryAfter);
                    assertThat(exception.getMessage()).doesNotContain("external-api-token");
                });
    }
}
