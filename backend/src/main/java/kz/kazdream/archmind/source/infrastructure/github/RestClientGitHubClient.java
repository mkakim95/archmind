package kz.kazdream.archmind.source.infrastructure.github;

import static kz.kazdream.archmind.source.infrastructure.SourceProviderHttpExchange.malformed;

import java.time.Duration;
import java.net.URI;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import kz.kazdream.archmind.source.application.port.out.SourceClientException;
import kz.kazdream.archmind.source.application.port.out.SourceFailureType;
import kz.kazdream.archmind.source.application.port.out.SourceRepositoryClient;
import kz.kazdream.archmind.source.domain.RepositoryCoordinates;
import kz.kazdream.archmind.source.domain.SourceBranch;
import kz.kazdream.archmind.source.domain.SourceChangeType;
import kz.kazdream.archmind.source.domain.SourceCommit;
import kz.kazdream.archmind.source.domain.SourceFileChange;
import kz.kazdream.archmind.source.domain.SourceLinkFormats;
import kz.kazdream.archmind.source.domain.SourceProject;
import kz.kazdream.archmind.source.domain.SourceProvider;
import kz.kazdream.archmind.source.infrastructure.GitTreeListing;
import kz.kazdream.archmind.source.infrastructure.ProviderRequestBudget;
import kz.kazdream.archmind.source.infrastructure.SourceProviderHttpExchange;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;

/**
 * GitHub REST adapter. Repositories are addressed by their {@code owner/repo}
 * path taken from the registered repository URL, so every read stays pinned to
 * the repository the catalog verified.
 */
public final class RestClientGitHubClient implements SourceRepositoryClient {

    private static final String RAW_CONTENT = "application/vnd.github.raw+json";
    private static final int PAGE_SIZE = 100;
    private static final int MAX_PAGES = 100;
    // GitHub reports the entire file list on page one, capped independently of commit pagination.
    private static final int COMPARE_FILE_LIMIT = 300;

    private final RestClient restClient;
    private final SourceProviderHttpExchange http;

    public RestClientGitHubClient(RestClient restClient, URI apiBaseUrl, ProviderRequestBudget budget) {
        this.restClient = restClient;
        this.http = new SourceProviderHttpExchange(
                "GitHub", apiBaseUrl, budget,
                RestClientGitHubClient::classifyRateLimit,
                RestClientGitHubClient::retryAfter);
    }

    @Override
    public SourceProvider provider() {
        return SourceProvider.GITHUB;
    }

    @Override
    public SourceProject getProject(RepositoryCoordinates repository) {
        RepositoryPath path = RepositoryPath.of(repository);
        JsonNode body = http.json(
                () -> restClient.get()
                        .uri(builder -> builder.pathSegment("repos", path.owner(), path.repository()).build())
                        .retrieve()
                        .toEntity(JsonNode.class),
                SourceFailureType.PROJECT_NOT_FOUND,
                "read GitHub repository");
        try {
            return new SourceProject(
                    body.path("id").asLong(0),
                    body.path("html_url").asText(null),
                    body.path("clone_url").asText(null),
                    body.path("ssh_url").asText(null));
        } catch (RuntimeException exception) {
            throw malformed("GitHub repository response is incomplete", exception);
        }
    }

    @Override
    public SourceBranch getBranch(RepositoryCoordinates repository, String branch) {
        RepositoryPath path = RepositoryPath.of(repository);
        JsonNode body = http.json(
                () -> restClient.get()
                        .uri(builder -> builder.pathSegment(
                                        "repos", path.owner(), path.repository(), "branches", branch)
                                .build())
                        .retrieve()
                        .toEntity(JsonNode.class),
                SourceFailureType.BRANCH_NOT_FOUND,
                "read GitHub branch");
        try {
            return new SourceBranch(
                    body.path("name").asText(null),
                    body.path("commit").path("sha").asText(null));
        } catch (RuntimeException exception) {
            throw malformed("GitHub branch response is incomplete", exception);
        }
    }

    @Override
    public SourceCommit getCommit(RepositoryCoordinates repository, String commitSha) {
        JsonNode body = commitResponse(repository, commitSha, 1);
        return mapCommit(body);
    }

    @Override
    public List<SourceFileChange> compare(
            RepositoryCoordinates repository, String beforeSha, String afterSha) {
        return compareWithCoverage(repository, beforeSha, afterSha).changes();
    }

    @Override
    public Comparison compareWithCoverage(RepositoryCoordinates repository, String beforeSha, String afterSha) {
        RepositoryPath path = RepositoryPath.of(repository);
        List<SourceFileChange> result = new ArrayList<>();
        for (int page = 1; page <= MAX_PAGES; page++) {
            JsonNode body = beforeSha == null
                    ? commitResponse(repository, afterSha, page)
                    : http.json(
                            comparePage(path, beforeSha, afterSha, page),
                            SourceFailureType.INVALID_REQUEST,
                            "compare GitHub commits");
            JsonNode files = body.path("files");
            if (files.isMissingNode() || files.isNull()) {
                return new Comparison(result, false);
            }
            if (!files.isArray()) {
                throw malformed("GitHub diff response is not an array", null);
            }
            files.forEach(file -> result.add(mapChange(file)));
            if (beforeSha != null) {
                boolean complete = beforeSha.equalsIgnoreCase(body.path("merge_base_commit").path("sha").asText(""))
                        && !body.path("truncated").asBoolean(false)
                        && files.size() < COMPARE_FILE_LIMIT;
                return new Comparison(result, complete);
            }
            if (files.size() < PAGE_SIZE) {
                return new Comparison(result, false);
            }
        }
        return new Comparison(result, false);
    }

    @Override
    public List<String> listFiles(RepositoryCoordinates repository, String commitSha) {
        RepositoryPath path = RepositoryPath.of(repository);
        JsonNode body = http.json(
                () -> restClient.get()
                        .uri(builder -> builder.pathSegment(
                                        "repos", path.owner(), path.repository(), "git", "trees", commitSha)
                                .queryParam("recursive", 1)
                                .build())
                        .retrieve()
                        .toEntity(JsonNode.class),
                SourceFailureType.INVALID_REQUEST,
                "enumerate GitHub repository tree");
        if (!body.path("truncated").isBoolean() || body.path("truncated").asBoolean()) {
            throw malformed(
                    "GitHub repository tree is too large to enumerate in one commit-pinned response", null);
        }
        var listing = new GitTreeListing();
        listing.addPage(body.path("tree"));
        return listing.paths();
    }

    @Override
    public String readFile(RepositoryCoordinates repository, String filePath, String commitSha) {
        RepositoryPath path = RepositoryPath.of(repository);
        return http.body(
                () -> restClient.get()
                        .uri(builder -> {
                            builder.pathSegment("repos", path.owner(), path.repository(), "contents");
                            for (String segment : filePath.split("/", -1)) {
                                builder.pathSegment(segment);
                            }
                            return builder.queryParam("ref", commitSha).build();
                        })
                        .headers(headers -> headers.set(HttpHeaders.ACCEPT, RAW_CONTENT))
                        .retrieve()
                        .body(String.class),
                SourceFailureType.FILE_NOT_FOUND,
                "read GitHub file",
                "GitHub file read timed out or could not connect",
                "GitHub file response is empty");
    }

    private JsonNode commitResponse(RepositoryCoordinates repository, String commitSha, int page) {
        RepositoryPath path = RepositoryPath.of(repository);
        return http.json(
                () -> restClient.get()
                        .uri(builder -> builder.pathSegment(
                                        "repos", path.owner(), path.repository(), "commits", commitSha)
                                .queryParam("page", page)
                                .queryParam("per_page", PAGE_SIZE)
                                .build())
                        .retrieve()
                        .toEntity(JsonNode.class),
                SourceFailureType.INVALID_REQUEST,
                "read GitHub commit");
    }

    private Supplier<ResponseEntity<JsonNode>> comparePage(
            RepositoryPath path, String beforeSha, String afterSha, int page) {
        return () -> restClient.get()
                .uri(builder -> builder.pathSegment(
                                "repos",
                                path.owner(),
                                path.repository(),
                                "compare",
                                beforeSha + "..." + afterSha)
                        .queryParam("page", page)
                        .queryParam("per_page", PAGE_SIZE)
                        .build())
                .retrieve()
                .toEntity(JsonNode.class);
    }

    private static SourceCommit mapCommit(JsonNode body) {
        try {
            String authored = body.path("commit").path("author").path("date").asText(null);
            String committed = body.path("commit").path("committer").path("date").asText(null);
            if (committed == null) {
                throw malformed("GitHub commit response is incomplete", null);
            }
            return new SourceCommit(
                    body.path("sha").asText(null),
                    authored == null ? null : Instant.parse(authored),
                    Instant.parse(committed));
        } catch (DateTimeParseException | IllegalArgumentException exception) {
            throw malformed("GitHub commit response is incomplete", exception);
        }
    }

    private static SourceFileChange mapChange(JsonNode node) {
        try {
            String filename = node.path("filename").asText(null);
            String previous = node.path("previous_filename").asText(null);
            String status = node.path("status").asText("");
            return switch (status) {
                case "added", "copied" -> new SourceFileChange(SourceChangeType.ADDED, filename, filename);
                case "removed" -> new SourceFileChange(SourceChangeType.DELETED, filename, filename);
                case "renamed" -> new SourceFileChange(SourceChangeType.RENAMED, previous, filename);
                case "modified", "changed" -> new SourceFileChange(SourceChangeType.MODIFIED, filename, filename);
                default -> throw malformed("Unknown GitHub diff status", null);
            };
        } catch (RuntimeException exception) {
            throw malformed("GitHub diff entry is incomplete", exception);
        }
    }

    private static Optional<SourceClientException> classifyRateLimit(
            RestClientResponseException exception) {
        int status = exception.getStatusCode().value();
        if (status == 403 && rateLimitExhausted(exception)) {
            return Optional.of(new SourceClientException(
                    SourceFailureType.RATE_LIMITED,
                    "GitHub rate limit was reached",
                    retryAfter(exception),
                    null));
        }
        return Optional.empty();
    }

    private static boolean rateLimitExhausted(RestClientResponseException exception) {
        String remaining = header(exception, "X-RateLimit-Remaining");
        return "0".equals(remaining) || header(exception, "Retry-After") != null;
    }

    private static Duration retryAfter(RestClientResponseException exception) {
        Duration retryAfter = SourceProviderHttpExchange.standardRetryAfter(exception);
        if (retryAfter != null) {
            return retryAfter;
        }
        String reset = header(exception, "X-RateLimit-Reset");
        if (reset == null) {
            return null;
        }
        try {
            Duration until = Duration.between(Instant.now(), Instant.ofEpochSecond(Long.parseLong(reset)));
            return until.isNegative() ? null : until;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static String header(RestClientResponseException exception, String name) {
        return exception.getResponseHeaders() == null
                ? null
                : exception.getResponseHeaders().getFirst(name);
    }

    private record RepositoryPath(String owner, String repository) {

        private static RepositoryPath of(RepositoryCoordinates coordinates) {
            String path = SourceLinkFormats.repositoryPath(coordinates.repositoryUrl());
            String[] segments = path.split("/");
            if (segments.length != 2 || segments[0].isBlank() || segments[1].isBlank()) {
                throw new IllegalArgumentException(
                        "GitHub repository URL must identify one owner and one repository");
            }
            return new RepositoryPath(segments[0], segments[1]);
        }
    }
}
