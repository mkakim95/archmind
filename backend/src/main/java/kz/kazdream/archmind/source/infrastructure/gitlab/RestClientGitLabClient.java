package kz.kazdream.archmind.source.infrastructure.gitlab;

import static kz.kazdream.archmind.source.infrastructure.SourceProviderHttpExchange.malformed;
import static kz.kazdream.archmind.source.infrastructure.SourceProviderHttpExchange.requiredBody;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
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
import kz.kazdream.archmind.source.infrastructure.SourceProviderHttpExchange;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

public final class RestClientGitLabClient implements SourceRepositoryClient {

    private static final int MAX_PAGES = 100;

    private final RestClient restClient;
    private final SourceProviderHttpExchange http;

    public RestClientGitLabClient(RestClient restClient) {
        this.restClient = restClient;
        this.http = new SourceProviderHttpExchange("GitLab");
    }

    @Override
    public SourceProvider provider() {
        return SourceProvider.GITLAB;
    }

    @Override
    public SourceProject getProject(RepositoryCoordinates repository) {
        String projectPath = SourceLinkFormats.repositoryPath(repository.repositoryUrl());
        JsonNode body = http.json(
                () -> restClient.get()
                        .uri(builder -> builder.pathSegment("projects", projectPath).build())
                        .retrieve()
                        .toEntity(JsonNode.class),
                SourceFailureType.PROJECT_NOT_FOUND,
                "read GitLab project");
        try {
            return new SourceProject(
                    body.path("id").asLong(0),
                    body.path("web_url").asText(null),
                    body.path("http_url_to_repo").asText(null),
                    body.path("ssh_url_to_repo").asText(null));
        } catch (RuntimeException exception) {
            throw malformed("GitLab project response is incomplete", exception);
        }
    }

    @Override
    public SourceBranch getBranch(RepositoryCoordinates repository, String branch) {
        long projectId = repository.requireProjectId();
        JsonNode body = http.json(
                () -> restClient.get()
                        .uri(builder -> builder.pathSegment(
                                        "projects",
                                        Long.toString(projectId),
                                        "repository",
                                        "branches",
                                        branch)
                                .build())
                        .retrieve()
                        .toEntity(JsonNode.class),
                SourceFailureType.BRANCH_NOT_FOUND,
                "read GitLab branch");
        try {
            return new SourceBranch(
                    body.path("name").asText(null),
                    body.path("commit").path("id").asText(null));
        } catch (RuntimeException exception) {
            throw malformed("GitLab branch response is incomplete", exception);
        }
    }

    @Override
    public SourceCommit getCommit(RepositoryCoordinates repository, String commitSha) {
        long projectId = repository.requireProjectId();
        JsonNode body = http.json(
                () -> restClient.get()
                        .uri(builder -> builder.pathSegment(
                                        "projects",
                                        Long.toString(projectId),
                                        "repository",
                                        "commits",
                                        commitSha)
                                .build())
                        .retrieve()
                        .toEntity(JsonNode.class),
                SourceFailureType.INVALID_REQUEST,
                "read GitLab commit");
        try {
            String authored = body.path("authored_date").asText(null);
            return new SourceCommit(
                    body.path("id").asText(null),
                    authored == null ? null : Instant.parse(authored),
                    Instant.parse(body.path("committed_date").asText()));
        } catch (DateTimeParseException | IllegalArgumentException exception) {
            throw malformed("GitLab commit response is incomplete", exception);
        }
    }

    @Override
    public List<SourceFileChange> compare(
            RepositoryCoordinates repository, String beforeSha, String afterSha) {
        long projectId = repository.requireProjectId();
        List<SourceFileChange> result = new ArrayList<>();
        int page = 1;
        while (page <= MAX_PAGES) {
            final int currentPage = page;
            ResponseEntity<JsonNode> response = http.request(
                    () -> beforeSha == null
                            ? restClient.get()
                                    .uri(builder -> builder.pathSegment(
                                                    "projects",
                                                    Long.toString(projectId),
                                                    "repository",
                                                    "commits",
                                                    afterSha,
                                                    "diff")
                                            .queryParam("page", currentPage)
                                            .queryParam("per_page", 100)
                                            .build())
                                    .retrieve()
                                    .toEntity(JsonNode.class)
                            : restClient.get()
                                    .uri(builder -> builder.pathSegment(
                                                    "projects",
                                                    Long.toString(projectId),
                                                    "repository",
                                                    "compare")
                                            .queryParam("from", beforeSha)
                                            .queryParam("to", afterSha)
                                            .queryParam("straight", true)
                                            .queryParam("page", currentPage)
                                            .queryParam("per_page", 100)
                                            .build())
                                    .retrieve()
                                    .toEntity(JsonNode.class),
                    SourceFailureType.INVALID_REQUEST,
                    "compare GitLab commits");
            JsonNode body = requiredBody(response, "GitLab diff response is empty");
            JsonNode diffs = beforeSha == null ? body : body.path("diffs");
            if (!diffs.isArray()) {
                throw malformed("GitLab diff response is not an array", null);
            }
            diffs.forEach(node -> result.add(mapChange(node)));

            String nextPage = response.getHeaders().getFirst("X-Next-Page");
            if (nextPage == null || nextPage.isBlank()) {
                return List.copyOf(result);
            }
            try {
                page = Integer.parseInt(nextPage);
            } catch (NumberFormatException exception) {
                throw malformed("GitLab pagination response is invalid", exception);
            }
        }
        throw malformed("GitLab pagination exceeded the safety limit", null);
    }

    @Override
    public List<String> listFiles(RepositoryCoordinates repository, String commitSha) {
        long projectId = repository.requireProjectId();
        List<String> result = new ArrayList<>();
        int page = 1;
        while (page <= MAX_PAGES) {
            final int currentPage = page;
            ResponseEntity<JsonNode> response = http.request(
                    () -> restClient.get()
                            .uri(builder -> builder.pathSegment(
                                            "projects",
                                            Long.toString(projectId),
                                            "repository",
                                            "tree")
                                    .queryParam("ref", commitSha)
                                    .queryParam("recursive", true)
                                    .queryParam("page", currentPage)
                                    .queryParam("per_page", 100)
                                    .build())
                            .retrieve()
                            .toEntity(JsonNode.class),
                    SourceFailureType.INVALID_REQUEST,
                    "enumerate GitLab repository tree");
            JsonNode body = requiredBody(response, "GitLab repository tree response is empty");
            if (!body.isArray()) {
                throw malformed("GitLab repository tree response is not an array", null);
            }
            for (JsonNode entry : body) {
                if ("blob".equals(entry.path("type").asText())) {
                    String path = entry.path("path").asText(null);
                    if (path == null || path.isBlank()) {
                        throw malformed("GitLab repository tree entry has no path", null);
                    }
                    result.add(path);
                }
            }
            String nextPage = response.getHeaders().getFirst("X-Next-Page");
            if (nextPage == null || nextPage.isBlank()) {
                return List.copyOf(result);
            }
            try {
                page = Integer.parseInt(nextPage);
            } catch (NumberFormatException exception) {
                throw malformed("GitLab pagination response is invalid", exception);
            }
        }
        throw malformed("GitLab pagination exceeded the safety limit", null);
    }

    @Override
    public String readFile(RepositoryCoordinates repository, String path, String commitSha) {
        long projectId = repository.requireProjectId();
        return http.body(
                () -> restClient.get()
                        .uri(builder -> builder.pathSegment(
                                        "projects",
                                        Long.toString(projectId),
                                        "repository",
                                        "files",
                                        path,
                                        "raw")
                                .queryParam("ref", commitSha)
                                .build())
                        .accept(MediaType.TEXT_PLAIN, MediaType.APPLICATION_OCTET_STREAM)
                        .retrieve()
                        .body(String.class),
                SourceFailureType.FILE_NOT_FOUND,
                "read GitLab file",
                "GitLab file read timed out or could not connect",
                "GitLab file response is empty");
    }

    private static SourceFileChange mapChange(JsonNode node) {
        try {
            String oldPath = node.path("old_path").asText(null);
            String newPath = node.path("new_path").asText(null);
            SourceChangeType type;
            if (node.path("renamed_file").asBoolean(false)) {
                type = SourceChangeType.RENAMED;
            } else if (node.path("new_file").asBoolean(false)) {
                type = SourceChangeType.ADDED;
            } else if (node.path("deleted_file").asBoolean(false)) {
                type = SourceChangeType.DELETED;
            } else {
                type = SourceChangeType.MODIFIED;
            }
            return new SourceFileChange(type, oldPath, newPath);
        } catch (RuntimeException exception) {
            throw malformed("GitLab diff entry is incomplete", exception);
        }
    }
}
