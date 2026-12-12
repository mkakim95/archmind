package kz.kazdream.archmind.source.infrastructure.gitea;

import static kz.kazdream.archmind.source.infrastructure.SourceProviderHttpExchange.malformed;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

/**
 * Gitea REST API v1 adapter. Repositories are addressed by their
 * {@code owner/repo} path taken from the registered repository URL, so every
 * read stays pinned to the repository the catalog verified.
 */
public final class RestClientGiteaClient implements SourceRepositoryClient {

    private static final int TREE_PAGE_SIZE = 1000;
    private static final int MAX_PAGES = 100;

    private final RestClient restClient;
    private final URI installation;
    private final SourceProviderHttpExchange http;

    public RestClientGiteaClient(RestClient restClient, URI apiBaseUrl, ProviderRequestBudget budget) {
        this.installation = GiteaClientConfiguration.installation(apiBaseUrl);
        this.restClient = restClient;
        this.http = new SourceProviderHttpExchange("Gitea", apiBaseUrl, budget);
    }

    @Override
    public SourceProvider provider() {
        return SourceProvider.GITEA;
    }

    @Override
    public SourceProject getProject(RepositoryCoordinates repository) {
        RepositoryPath path = repositoryPath(repository);
        JsonNode body = http.json(
                () -> restClient.get()
                        .uri(builder -> builder.pathSegment("repos", path.owner(), path.repository()).build())
                        .retrieve()
                        .toEntity(JsonNode.class),
                SourceFailureType.PROJECT_NOT_FOUND,
                "read Gitea repository");
        try {
            return new SourceProject(
                    body.path("id").asLong(0),
                    body.path("html_url").asText(null),
                    body.path("clone_url").asText(null),
                    body.path("ssh_url").asText(null));
        } catch (RuntimeException exception) {
            throw malformed("Gitea repository response is incomplete", exception);
        }
    }

    @Override
    public SourceBranch getBranch(RepositoryCoordinates repository, String branch) {
        RepositoryPath path = repositoryPath(repository);
        JsonNode body = http.json(
                () -> restClient.get()
                        .uri(builder -> {
                            builder.pathSegment("repos", path.owner(), path.repository(), "branches");
                            for (String segment : branch.split("/", -1)) {
                                builder.pathSegment(segment);
                            }
                            return builder.build();
                        })
                        .retrieve()
                        .toEntity(JsonNode.class),
                SourceFailureType.BRANCH_NOT_FOUND,
                "read Gitea branch");
        try {
            JsonNode commit = body.path("commit");
            String commitSha = textOrNull(commit, "id");
            if (commitSha == null) {
                commitSha = textOrNull(commit, "sha");
            }
            return new SourceBranch(textOrNull(body, "name"), commitSha);
        } catch (RuntimeException exception) {
            throw malformed("Gitea branch response is incomplete", exception);
        }
    }

    @Override
    public SourceCommit getCommit(RepositoryCoordinates repository, String commitSha) {
        return mapCommit(commitResponse(repository, commitSha));
    }

    @Override
    public List<SourceFileChange> compare(
            RepositoryCoordinates repository, String beforeSha, String afterSha) {
        return compareWithCoverage(repository, beforeSha, afterSha).changes();
    }

    @Override
    public Comparison compareWithCoverage(RepositoryCoordinates repository, String beforeSha, String afterSha) {
        if (beforeSha == null) {
            JsonNode body = commitResponse(repository, afterSha);
            return new Comparison(mapFileList(body.path("files")), false);
        }

        RepositoryPath path = repositoryPath(repository);
        JsonNode body = http.json(
                () -> restClient.get()
                        .uri(builder -> builder.pathSegment(
                                        "repos",
                                        path.owner(),
                                        path.repository(),
                                        "compare",
                                        beforeSha + "..." + afterSha)
                                .build())
                        .retrieve()
                        .toEntity(JsonNode.class),
                SourceFailureType.INVALID_REQUEST,
                "compare Gitea commits");

        JsonNode files = body.path("files");
        if (!files.isMissingNode() && !files.isNull()) {
            // The top-level variant gives no verified sequence of parents.
            return new Comparison(mapFileList(files), false);
        }

        JsonNode commits = body.path("commits");
        if (commits.isMissingNode() || commits.isNull()) {
            return new Comparison(List.of(), false);
        }
        if (!commits.isArray()) {
            throw malformed("Gitea compare response is not an array", null);
        }
        boolean complete = !body.path("truncated").asBoolean(false)
                && body.path("total_commits").asInt(-1) == commits.size()
                && coversRange(commits, beforeSha, afterSha);
        return new Comparison(foldCommitChanges(commits, afterSha), complete);
    }

    /** Merge diffs and gaps cannot be reconstructed from a sequence of per-commit file lists. */
    private static boolean coversRange(JsonNode commits, String beforeSha, String afterSha) {
        boolean newestFirst = commits.size() > 1 && afterSha.equalsIgnoreCase(textOrNull(commits.get(0), "sha"));
        String previous = beforeSha;
        for (int index = 0; index < commits.size(); index++) {
            JsonNode commit = commits.get(newestFirst ? commits.size() - 1 - index : index);
            JsonNode parents = commit.path("parents");
            JsonNode files = commit.path("files");
            if (!parents.isArray() || parents.size() != 1
                    || !previous.equalsIgnoreCase(textOrNull(parents.get(0), "sha"))
                    || !files.isArray() || commit.path("truncated").asBoolean(false)) {
                return false;
            }
            for (var file : files) {
                // Only added/removed/modified can be folded independently by path.
                if (!List.of("added", "modified", "removed", "deleted").contains(file.path("status").asText(""))) {
                    return false;
                }
            }
            previous = textOrNull(commit, "sha");
            if (previous == null) {
                return false;
            }
        }
        return afterSha.equalsIgnoreCase(previous);
    }

    @Override
    public List<String> listFiles(RepositoryCoordinates repository, String commitSha) {
        RepositoryPath path = repositoryPath(repository);
        var listing = new GitTreeListing();
        int total = -1;
        for (int page = 1; page <= MAX_PAGES; page++) {
            final int currentPage = page;
            JsonNode body = http.json(
                    () -> restClient.get()
                            .uri(builder -> builder.pathSegment(
                                            "repos", path.owner(), path.repository(), "git", "trees", commitSha)
                                    .queryParam("recursive", 1)
                                    .queryParam("page", currentPage)
                                    .queryParam("per_page", TREE_PAGE_SIZE)
                                    .build())
                            .retrieve()
                            .toEntity(JsonNode.class),
                    SourceFailureType.INVALID_REQUEST,
                    "enumerate Gitea repository tree");
            JsonNode tree = body.path("tree");
            int count = body.path("total_count").asInt(-1);
            if (!body.path("truncated").isBoolean() || body.path("page").asInt(-1) != page
                    || count < 0 || (page > 1 && total != count)) {
                throw malformed("Gitea tree pagination is incomplete", null);
            }
            total = count;
            listing.addPage(tree);
            if (!body.path("truncated").asBoolean()) {
                if (listing.count() != total) {
                    throw malformed("Gitea tree count does not match the listing", null);
                }
                return listing.paths();
            }
            if (tree.isEmpty() || listing.count() >= total) {
                throw malformed("Gitea tree pagination made no progress", null);
            }
        }
        throw malformed("Gitea repository tree pagination exceeded the safety limit", null);
    }

    @Override
    public String readFile(RepositoryCoordinates repository, String filePath, String commitSha) {
        RepositoryPath path = repositoryPath(repository);
        JsonNode body = http.json(
                () -> restClient.get()
                        .uri(builder -> {
                            builder.pathSegment("repos", path.owner(), path.repository(), "contents");
                            for (String segment : filePath.split("/", -1)) {
                                builder.pathSegment(segment);
                            }
                            return builder.queryParam("ref", commitSha).build();
                        })
                        .retrieve()
                        .toEntity(JsonNode.class),
                SourceFailureType.FILE_NOT_FOUND,
                "read Gitea file");

        if (!body.isObject()) {
            throw malformed("Gitea file response is not an object", null);
        }
        String type = textOrNull(body, "type");
        if (type != null && !"file".equals(type)) {
            throw malformed("Gitea file response is not a file", null);
        }
        JsonNode contentNode = body.path("content");
        if (!contentNode.isTextual()) {
            throw malformed("Gitea file response is empty", null);
        }
        String encoding = textOrNull(body, "encoding");
        if (encoding != null && !"base64".equalsIgnoreCase(encoding)) {
            throw malformed("Gitea file encoding is unsupported", null);
        }
        try {
            byte[] decoded = Base64.getMimeDecoder().decode(contentNode.asText());
            return new String(decoded, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException exception) {
            throw malformed("Gitea file content is not valid base64", exception);
        }
    }

    private JsonNode commitResponse(RepositoryCoordinates repository, String commitSha) {
        RepositoryPath path = repositoryPath(repository);
        return http.json(
                () -> restClient.get()
                        .uri(builder -> builder.pathSegment(
                                        "repos", path.owner(), path.repository(), "git", "commits", commitSha)
                                .build())
                        .retrieve()
                        .toEntity(JsonNode.class),
                SourceFailureType.INVALID_REQUEST,
                "read Gitea commit");
    }

    private static SourceCommit mapCommit(JsonNode body) {
        try {
            String authored = textOrNull(body.path("commit").path("author"), "date");
            String committed = textOrNull(body.path("commit").path("committer"), "date");
            if (committed == null) {
                committed = textOrNull(body, "created");
            }
            if (committed == null) {
                throw malformed("Gitea commit response is incomplete", null);
            }
            return new SourceCommit(
                    textOrNull(body, "sha"),
                    authored == null ? null : parseInstant(authored),
                    parseInstant(committed));
        } catch (DateTimeParseException | IllegalArgumentException exception) {
            throw malformed("Gitea commit response is incomplete", exception);
        }
    }

    private static Instant parseInstant(String value) {
        return OffsetDateTime.parse(value).toInstant();
    }

    private static List<SourceFileChange> mapFileList(JsonNode files) {
        if (files.isMissingNode() || files.isNull()) {
            return List.of();
        }
        if (!files.isArray()) {
            throw malformed("Gitea diff response is not an array", null);
        }
        List<SourceFileChange> result = new ArrayList<>();
        for (JsonNode file : files) {
            result.add(mapChange(file));
        }
        return List.copyOf(result);
    }

    /**
     * Gitea's compare endpoint returns per-commit affected files rather than a
     * single aggregated file list. Folding them chronologically produces one net
     * change per target path so files added and later removed in the same push
     * are not requested at {@code afterSha}.
     */
    private static List<SourceFileChange> foldCommitChanges(JsonNode commits, String afterSha) {
        boolean newestFirst = commits.size() > 1
                && afterSha.equalsIgnoreCase(commits.get(0).path("sha").asText(""));
        Map<String, SourceFileChange> netByPath = new LinkedHashMap<>();
        for (int index = 0; index < commits.size(); index++) {
            JsonNode commit = commits.get(newestFirst ? commits.size() - 1 - index : index);
            JsonNode files = commit.path("files");
            if (files.isMissingNode() || files.isNull()) {
                continue;
            }
            if (!files.isArray()) {
                throw malformed("Gitea diff response is not an array", null);
            }
            for (JsonNode file : files) {
                applyChange(netByPath, mapChange(file));
            }
        }
        return List.copyOf(netByPath.values());
    }

    private static void applyChange(Map<String, SourceFileChange> netByPath, SourceFileChange change) {
        switch (change.type()) {
            case ADDED -> {
                SourceFileChange prior = netByPath.get(change.newPath());
                if (prior != null && prior.type() == SourceChangeType.DELETED) {
                    netByPath.put(
                            change.newPath(),
                            new SourceFileChange(SourceChangeType.MODIFIED, change.newPath(), change.newPath()));
                } else {
                    netByPath.put(change.newPath(), change);
                }
            }
            case MODIFIED -> {
                SourceFileChange prior = netByPath.get(change.newPath());
                if (prior == null || prior.type() == SourceChangeType.DELETED) {
                    netByPath.put(change.newPath(), change);
                }
            }
            case DELETED -> {
                SourceFileChange prior = netByPath.remove(change.newPath());
                if (prior == null) {
                    netByPath.put(change.newPath(), change);
                } else if (prior.type() == SourceChangeType.RENAMED) {
                    netByPath.put(
                            prior.oldPath(),
                            new SourceFileChange(SourceChangeType.DELETED, prior.oldPath(), prior.oldPath()));
                } else if (prior.type() != SourceChangeType.ADDED) {
                    netByPath.put(change.newPath(), change);
                }
            }
            case RENAMED -> {
                SourceFileChange prior = netByPath.remove(change.oldPath());
                if (prior == null) {
                    netByPath.put(change.newPath(), change);
                } else if (prior.type() == SourceChangeType.ADDED) {
                    netByPath.put(
                            change.newPath(),
                            new SourceFileChange(SourceChangeType.ADDED, change.newPath(), change.newPath()));
                } else if (prior.type() == SourceChangeType.RENAMED) {
                    SourceFileChange combined = prior.oldPath().equals(change.newPath())
                            ? new SourceFileChange(SourceChangeType.MODIFIED, change.newPath(), change.newPath())
                            : new SourceFileChange(SourceChangeType.RENAMED, prior.oldPath(), change.newPath());
                    netByPath.put(change.newPath(), combined);
                } else {
                    netByPath.put(change.newPath(), change);
                }
            }
        }
    }

    private static SourceFileChange mapChange(JsonNode node) {
        try {
            String filename = textOrNull(node, "filename");
            String previous = textOrNull(node, "previous_filename");
            String status = node.path("status").asText("").toLowerCase(Locale.ROOT);
            return switch (status) {
                case "added", "copied" -> new SourceFileChange(SourceChangeType.ADDED, filename, filename);
                case "deleted", "removed" -> new SourceFileChange(SourceChangeType.DELETED, filename, filename);
                case "renamed" -> previous != null && !previous.equals(filename)
                        ? new SourceFileChange(SourceChangeType.RENAMED, previous, filename)
                        : new SourceFileChange(SourceChangeType.MODIFIED, filename, filename);
                default -> new SourceFileChange(SourceChangeType.MODIFIED, filename, filename);
            };
        } catch (RuntimeException exception) {
            throw malformed("Gitea diff entry is incomplete", exception);
        }
    }

    private static String textOrNull(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isTextual() && !value.asText().isBlank() ? value.asText() : null;
    }

    private record RepositoryPath(String owner, String repository) {}

    private RepositoryPath repositoryPath(RepositoryCoordinates coordinates) {
        String url = coordinates.repositoryUrl();
        String path = SourceLinkFormats.repositoryPath(url);
        // Strip only the configured HTTP installation prefix. SSH paths and
        // existing two-segment registrations keep their original interpretation.
        if (!installation.getPath().equals("/") && url.startsWith(installation.toString())
                && path.split("/").length > 2) {
            path = path.substring(installation.getPath().length() - 1);
        }
        String[] segments = path.split("/");
        if (segments.length != 2 || segments[0].isBlank() || segments[1].isBlank()) {
            throw new IllegalArgumentException("Gitea repository URL must identify one owner and one repository");
        }
        return new RepositoryPath(segments[0], segments[1]);
    }
}
