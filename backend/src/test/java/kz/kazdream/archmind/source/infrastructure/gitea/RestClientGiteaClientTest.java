package kz.kazdream.archmind.source.infrastructure.gitea;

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
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import kz.kazdream.archmind.source.application.port.out.SourceClientException;
import kz.kazdream.archmind.source.application.port.out.SourceFailureType;
import kz.kazdream.archmind.source.domain.RepositoryCoordinates;
import kz.kazdream.archmind.source.domain.SourceChangeType;
import kz.kazdream.archmind.source.domain.SourceFileChange;
import kz.kazdream.archmind.source.domain.SourceProvider;
import kz.kazdream.archmind.source.infrastructure.ProviderRequestBudget;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class RestClientGiteaClientTest {
    private final ProviderRequestBudget budget = new ProviderRequestBudget(
            java.time.Clock.systemUTC(), 4, 1000, java.time.Duration.ofSeconds(2));

    private static final String BASE_URL = "https://gitea.example.com/api/v1";
    private static final String BEFORE = "a".repeat(40);
    private static final String MID = "c".repeat(40);
    private static final String AFTER = "b".repeat(40);
    private static final RepositoryCoordinates ORDERS = new RepositoryCoordinates(
            SourceProvider.GITEA, 42, "https://gitea.example.com/acme/orders.git");

    private MockRestServiceServer server;
    private RestClientGiteaClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder()
                .baseUrl(BASE_URL)
                .defaultHeader(HttpHeaders.AUTHORIZATION, "token external-gitea-token");
        server = MockRestServiceServer.bindTo(builder).build();
        client = new RestClientGiteaClient(builder.build(), java.net.URI.create(BASE_URL), budget);
    }

    @Test
    void importedProjectUnderConfiguredInstallationPrefixCanBeIndexed() {
        var base = java.net.URI.create("https://gitea.example.com/forge/api/v1");
        var builder = RestClient.builder().baseUrl(base.toString());
        var stub = MockRestServiceServer.bindTo(builder).build();
        var rest = builder.build();
        stub.expect(requestTo(base + "/orgs/team/repos?page=1&limit=50")).andRespond(withSuccess("""
                [{"id":41,"full_name":"team/source-service","default_branch":"main",
                  "clone_url":"https://gitea.example.com/forge/team/source-service.git",
                  "archived":false,"fork":false,"empty":false}]
                """, MediaType.APPLICATION_JSON));
        stub.expect(requestTo(base + "/repos/team/source-service/branches/main")).andRespond(withSuccess("""
                {"name":"main","commit":{"id":"%s"}}
                """.formatted(AFTER), MediaType.APPLICATION_JSON));
        var entry = new GiteaOrganizationDiscovery(rest, base, budget).list("team", null, 50).items().getFirst();
        var coordinates = new RepositoryCoordinates(SourceProvider.GITEA, entry.projectId(), entry.repositoryUrl());
        var properties = new GiteaProperties(base, "", "", Duration.ofSeconds(1), Duration.ofSeconds(1));
        var reader = new GiteaClientConfiguration().giteaClient(rest, properties, budget);
        assertThat(reader.getBranch(coordinates, entry.defaultBranch()).headCommitSha()).isEqualTo(AFTER);
        stub.verify();
    }

    @Test
    void preservesUncertainRenameMetadataButRejectsAnUnverifiedBase() {
        server.expect(requestTo(containsString("/compare/" + BEFORE + "..." + AFTER)))
                .andRespond(withSuccess("""
                        {"files":[{"status":"renamed","previous_filename":"A.java","filename":"src/test/java/A.java"}]}
                        """, MediaType.APPLICATION_JSON));
        var comparison = client.compareWithCoverage(ORDERS, BEFORE, AFTER);
        assertThat(comparison.complete()).isFalse();
        assertThat(comparison.changes()).containsExactly(
                new SourceFileChange(SourceChangeType.RENAMED, "A.java", "src/test/java/A.java"));
        server.verify();
    }

    @Test
    void onlyAcceptsComparisonsThatAccountForTheEntireParentChain() {
        String response = """
                {"total_commits":%d,"commits":[{"sha":"%s","parents":[{"sha":"%s"}],
                "files":[{"filename":"src/A.java","status":"modified"}]}]}
                """;
        for (String body : new String[] {response.formatted(1, AFTER, BEFORE),
                response.formatted(2, AFTER, BEFORE), response.formatted(1, AFTER, MID)}) {
            server.expect(requestTo(containsString("/compare/" + BEFORE + "..." + AFTER)))
                    .andRespond(withSuccess(body, MediaType.APPLICATION_JSON));
        }
        assertThat(client.compareWithCoverage(ORDERS, BEFORE, AFTER).complete()).isTrue();
        assertThat(client.compareWithCoverage(ORDERS, BEFORE, AFTER).complete()).isFalse();
        assertThat(client.compareWithCoverage(ORDERS, BEFORE, AFTER).complete()).isFalse();
        server.verify();
    }

    @Test
    void refusesAnEarlyFinalPageBeforeTheAdvertisedCount() {
        server.expect(requestTo(containsString("/git/trees/" + AFTER)))
                .andRespond(withSuccess("""
                        {"tree":[{"type":"blob","path":"A.java"}],"truncated":false,"page":1,"total_count":2}
                        """, MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client.listFiles(ORDERS, AFTER)).isInstanceOf(SourceClientException.class);
        server.verify();
    }

    @Test
    void readsRepositoryBranchAndCommitMetadataIncludingOffsetTimestamps() {
        server.expect(requestTo(BASE_URL + "/repos/acme/orders"))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "token external-gitea-token"))
                .andRespond(withSuccess("""
                        {
                          "id": 42,
                          "html_url": "https://gitea.example.com/acme/orders",
                          "clone_url": "https://gitea.example.com/acme/orders.git",
                          "ssh_url": "git@gitea.example.com:acme/orders.git"
                        }
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE_URL + "/repos/acme/orders/branches/release/1.0"))
                .andRespond(withSuccess("""
                        {"name":"release/1.0","commit":{"id":"%s"}}
                        """.formatted(AFTER), MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE_URL + "/repos/acme/orders/git/commits/" + AFTER))
                .andRespond(withSuccess("""
                        {
                          "sha":"%s",
                          "commit":{
                            "author":{"date":"2026-07-21T11:59:00+02:00"},
                            "committer":{"date":"2026-07-21T12:00:00+02:00"}
                          }
                        }
                        """.formatted(AFTER), MediaType.APPLICATION_JSON));

        var project = client.getProject(ORDERS);
        var branch = client.getBranch(ORDERS, "release/1.0");
        var commit = client.getCommit(ORDERS, AFTER);

        assertThat(project.id()).isEqualTo(42);
        assertThat(project.webUrl()).isEqualTo("https://gitea.example.com/acme/orders");
        assertThat(project.httpRepositoryUrl()).isEqualTo("https://gitea.example.com/acme/orders.git");
        assertThat(project.sshRepositoryUrl()).isEqualTo("git@gitea.example.com:acme/orders.git");
        assertThat(branch.name()).isEqualTo("release/1.0");
        assertThat(branch.headCommitSha()).isEqualTo(AFTER);
        assertThat(commit.authoredAt()).isEqualTo(Instant.parse("2026-07-21T09:59:00Z"));
        assertThat(commit.committedAt()).isEqualTo(Instant.parse("2026-07-21T10:00:00Z"));
        server.verify();
    }

    @Test
    void mapsTopLevelCompareFilesWhenPresent() {
        server.expect(requestTo(BASE_URL + "/repos/acme/orders/compare/" + BEFORE + "..." + AFTER))
                .andRespond(withSuccess("""
                        {"files":[
                          {"filename":"src/New.java","status":"added"},
                          {"filename":"src/App.java","status":"modified"},
                          {"filename":"src/Old.java","status":"deleted"},
                          {"filename":"src/B.java","previous_filename":"src/A.java","status":"renamed"}
                        ]}
                        """, MediaType.APPLICATION_JSON));

        var changes = client.compare(ORDERS, BEFORE, AFTER);

        assertThat(changes).containsExactly(
                new SourceFileChange(SourceChangeType.ADDED, "src/New.java", "src/New.java"),
                new SourceFileChange(SourceChangeType.MODIFIED, "src/App.java", "src/App.java"),
                new SourceFileChange(SourceChangeType.DELETED, "src/Old.java", "src/Old.java"),
                new SourceFileChange(SourceChangeType.RENAMED, "src/A.java", "src/B.java"));
        server.verify();
    }

    @Test
    void foldsPerCommitCompareFilesChronologicallyWhenTopLevelFilesAreAbsent() {
        server.expect(requestTo(BASE_URL + "/repos/acme/orders/compare/" + BEFORE + "..." + AFTER))
                .andRespond(withSuccess("""
                        {
                          "total_commits": 2,
                          "commits": [
                            {
                              "sha": "%s",
                              "files": [
                                {"filename": "src/Temp.java", "status": "deleted"},
                                {"filename": "src/App.java", "status": "modified"},
                                {"filename": "src/New.java", "status": "modified"}
                              ]
                            },
                            {
                              "sha": "%s",
                              "files": [
                                {"filename": "src/Temp.java", "status": "added"},
                                {"filename": "src/New.java", "status": "added"},
                                {"filename": "src/Old.java", "status": "deleted"}
                              ]
                            }
                          ]
                        }
                        """.formatted(AFTER, MID), MediaType.APPLICATION_JSON));

        var changes = client.compare(ORDERS, BEFORE, AFTER);

        assertThat(changes).containsExactly(
                new SourceFileChange(SourceChangeType.ADDED, "src/New.java", "src/New.java"),
                new SourceFileChange(SourceChangeType.DELETED, "src/Old.java", "src/Old.java"),
                new SourceFileChange(SourceChangeType.MODIFIED, "src/App.java", "src/App.java"));
        server.verify();
    }

    @Test
    void readsFirstCommitDiffAndDecodesBase64FileContentPinnedToCommit() {
        String source = "package com.acme;\nclass App {}\n";
        String encoded = Base64.getMimeEncoder(16, "\n".getBytes(StandardCharsets.UTF_8))
                .encodeToString(source.getBytes(StandardCharsets.UTF_8));
        server.expect(requestTo(BASE_URL + "/repos/acme/orders/git/commits/" + AFTER))
                .andRespond(withSuccess("""
                        {
                          "sha":"%s",
                          "commit":{"committer":{"date":"2026-07-21T10:00:00Z"}},
                          "files":[{"filename":"src/App.java","status":"added"}]
                        }
                        """.formatted(AFTER), MediaType.APPLICATION_JSON));
        server.expect(requestTo(containsString("/repos/acme/orders/contents/src/App.java")))
                .andExpect(queryParam("ref", AFTER))
                .andRespond(withSuccess("""
                        {
                          "type": "file",
                          "encoding": "base64",
                          "content": "%s"
                        }
                        """.formatted(encoded.replace("\n", "\\n")), MediaType.APPLICATION_JSON));

        assertThat(client.compare(ORDERS, null, AFTER)).containsExactly(
                new SourceFileChange(SourceChangeType.ADDED, "src/App.java", "src/App.java"));
        assertThat(client.readFile(ORDERS, "src/App.java", AFTER)).isEqualTo(source);
        server.verify();
    }

    @Test
    void paginatesGitTreesAcrossPagesAndCollectsOnlyBlobs() {
        server.expect(requestTo(containsString("/repos/acme/orders/git/trees/" + AFTER)))
                .andExpect(queryParam("recursive", "1"))
                .andExpect(queryParam("page", "1"))
                .andExpect(queryParam("per_page", "1000"))
                .andRespond(withSuccess("""
                        {"truncated": true, "page": 1, "total_count": 3, "tree":[
                          {"type":"tree","path":"src"},
                          {"type":"blob","path":"src/App.java"}
                        ]}
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo(containsString("/repos/acme/orders/git/trees/" + AFTER)))
                .andExpect(queryParam("recursive", "1"))
                .andExpect(queryParam("page", "2"))
                .andExpect(queryParam("per_page", "1000"))
                .andRespond(withSuccess("""
                        {"truncated": false, "page": 2, "total_count": 3, "tree":[
                          {"type":"blob","path":"pom.xml"}
                        ]}
                        """, MediaType.APPLICATION_JSON));

        assertThat(client.listFiles(ORDERS, AFTER)).containsExactly("src/App.java", "pom.xml");
        server.verify();

        server.reset();
        server.expect(requestTo(containsString("/repos/acme/orders/git/trees/" + AFTER)))
                .andRespond(withSuccess("""
                        {"truncated": true, "page": 1, "tree":[]}
                        """, MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.listFiles(ORDERS, AFTER))
                .isInstanceOfSatisfying(SourceClientException.class, exception ->
                        assertThat(exception.failureType())
                                .isEqualTo(SourceFailureType.MALFORMED_RESPONSE));
        server.verify();
    }

    @Test
    void discoveryCooldownAlsoDefersFileReadsOnTheSameInstallation() {
        var builder = RestClient.builder().baseUrl(BASE_URL);
        var inventory = MockRestServiceServer.bindTo(builder).build();
        inventory.expect(requestTo(BASE_URL + "/orgs/acme/repos?page=1&limit=50"))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).header(HttpHeaders.RETRY_AFTER, "60"));
        var discovery = new GiteaOrganizationDiscovery(builder.build(), java.net.URI.create(BASE_URL), budget);
        assertThatThrownBy(() -> discovery.list("acme", null, 50))
                .isInstanceOfSatisfying(SourceClientException.class, failure ->
                        assertThat(failure.failureType()).isEqualTo(SourceFailureType.RATE_LIMITED));
        assertThatThrownBy(() -> client.readFile(ORDERS, "app.yml", AFTER))
                .isInstanceOfSatisfying(SourceClientException.class, failure ->
                        assertThat(failure.failureType()).isEqualTo(SourceFailureType.ADMISSION_DELAY));
        inventory.verify();
        server.verify();
    }

    @Test
    void rateLimitDefersSubsequentCallsWithoutSendingAnotherRequest() {
        server.expect(requestTo(BASE_URL + "/repos/acme/orders"))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS)
                        .header(HttpHeaders.RETRY_AFTER, "7"));
        assertFailure(SourceFailureType.RATE_LIMITED, true, Duration.ofSeconds(7));
        server.verify();
        assertThatThrownBy(() -> client.getProject(ORDERS))
                .isInstanceOfSatisfying(SourceClientException.class, failure ->
                        assertThat(failure.failureType()).isEqualTo(SourceFailureType.ADMISSION_DELAY));
    }

    @Test
    void classifiesProviderFailuresWithoutExposingAccessTokens() {
        server.expect(requestTo(BASE_URL + "/repos/acme/orders"))
                .andRespond(withStatus(HttpStatus.FORBIDDEN));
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
                        SourceProvider.GITEA, "https://gitea.example.com/acme")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private void assertFailure(SourceFailureType type, boolean retryable, Duration retryAfter) {
        assertThatThrownBy(() -> client.getProject(ORDERS))
                .isInstanceOfSatisfying(SourceClientException.class, exception -> {
                    assertThat(exception.failureType()).isEqualTo(type);
                    assertThat(exception.retryable()).isEqualTo(retryable);
                    assertThat(exception.retryAfter()).isEqualTo(retryAfter);
                    assertThat(exception.getMessage()).doesNotContain("external-gitea-token");
                });
    }
}
