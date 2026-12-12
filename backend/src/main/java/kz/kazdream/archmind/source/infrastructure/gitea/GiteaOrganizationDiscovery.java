package kz.kazdream.archmind.source.infrastructure.gitea;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Locale;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import kz.kazdream.archmind.source.application.port.out.RepositoryDiscoveryClient;
import kz.kazdream.archmind.source.application.port.out.SourceClientException;
import kz.kazdream.archmind.source.application.port.out.SourceFailureType;
import kz.kazdream.archmind.source.domain.SourceProvider;
import kz.kazdream.archmind.source.infrastructure.ProviderRequestBudget;
import kz.kazdream.archmind.source.infrastructure.SourceProviderHttpExchange;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;

final class GiteaOrganizationDiscovery implements RepositoryDiscoveryClient {
    private static final Pattern SEGMENT = Pattern.compile("[A-Za-z0-9_.-]+");
    private static final Pattern LINK = Pattern.compile("<([^>]+)>\\s*;\\s*rel=\"?([a-z]+)\"?");
    private final RestClient restClient;
    private final SourceProviderHttpExchange http;
    private final URI installation;

    GiteaOrganizationDiscovery(RestClient restClient, URI apiBaseUrl, ProviderRequestBudget budget) {
        this.http = new SourceProviderHttpExchange("Gitea", apiBaseUrl, budget);
        this.restClient = restClient;
        this.installation = GiteaClientConfiguration.installation(apiBaseUrl);
    }

    @Override
    public SourceProvider provider() {
        return SourceProvider.GITEA;
    }

    @Override
    public String normalizeNamespace(String namespace) {
        String value = RepositoryDiscoveryClient.super.normalizeNamespace(namespace);
        if (!segment(value)) {
            throw new IllegalArgumentException("Expected one Gitea organization name");
        }
        return value.toLowerCase(Locale.ROOT);
    }

    @Override
    public Page list(String namespace, String cursor, int limit) {
        String organization = normalizeNamespace(namespace);
        int page = cursor == null ? 1 : Integer.parseInt(cursor);
        if (page < 1 || page == Integer.MAX_VALUE || limit < 1 || limit > 100
                || cursor != null && !cursor.equals(Integer.toString(page))) {
            throw new IllegalArgumentException("Invalid discovery page or limit");
        }

        var response = request(() -> restClient.get()
                .uri(b -> b.pathSegment("orgs", organization, "repos")
                        .queryParam("page", page).queryParam("limit", limit).build())
                .retrieve().toEntity(JsonNode.class), "list organization repositories");
        var body = response.getBody();
        if (!body.isArray() || body.size() > limit) {
            throw malformed();
        }
        var items = new ArrayList<Entry>();
        var ids = new HashSet<Long>();
        for (JsonNode row : body) {
            Entry entry = entry(organization, row);
            if (!ids.add(entry.projectId())) {
                throw malformed();
            }
            items.add(entry);
        }
        Long total = totalCount(response.getHeaders());
        boolean probeNext = !items.isEmpty() && !(page == 1 && total != null && items.size() == total);
        boolean more = hasNext(response.getHeaders(), page, probeNext);
        if (more && items.isEmpty() || total != null && (items.size() > total
                || page == 1 && more != (items.size() < total))) {
            throw malformed();
        }
        return new Page(items, more ? Integer.toString(page + 1) : null, total);
    }

    @Override
    public Entry refresh(Entry original) {
        String[] parts = original.fullName().split("/", -1);
        if (parts.length != 2 || !segment(parts[0]) || !segment(parts[1])) {
            throw new IllegalArgumentException("Invalid repository name");
        }
        var response = request(() -> restClient.get()
                .uri(b -> b.pathSegment("repos", parts[0], parts[1]).build())
                .retrieve().toEntity(JsonNode.class), "refresh repository metadata");
        Entry current = entry(parts[0], response.getBody());
        if (current.projectId() != original.projectId() || !current.fullName().equals(original.fullName())) {
            throw malformed();
        }
        return current;
    }

    private ResponseEntity<JsonNode> request(Supplier<ResponseEntity<JsonNode>> call, String operation) {
        try {
            var response = http.request(call, SourceFailureType.PROJECT_NOT_FOUND, operation);
            if (response.getStatusCode().value() != 200 || response.getBody() == null) {
                throw malformed();
            }
            return response;
        } catch (SourceClientException e) {
            // Transport causes can contain response bodies. Keep only the classified error.
            throw new SourceClientException(e.failureType(), e.getMessage(), e.retryAfter(), null);
        } catch (RestClientException e) {
            throw malformed();
        }
    }

    private Entry entry(String organization, JsonNode row) {
        JsonNode id = row.path("id");
        String name = row.path("full_name").asString("");
        String[] parts = name.split("/", -1);
        if (!id.isIntegralNumber() || !id.canConvertToLong() || id.asLong() <= 0
                || parts.length != 2 || !organization.equalsIgnoreCase(parts[0])
                || !segment(parts[0]) || !segment(parts[1])) {
            throw malformed();
        }
        URI expected = installation.resolve(name + ".git");
        if (!expected.toString().equals(row.path("clone_url").asString(""))) {
            throw malformed();
        }
        JsonNode branch = row.path("default_branch");
        if (!branch.isMissingNode() && !branch.isNull() && !branch.isString()) {
            throw malformed();
        }
        String value = branch.asString("");
        return new Entry(id.asLong(), name, expected.toString(), value.isBlank() ? null : value,
                flag(row, "archived"), flag(row, "empty"), flag(row, "fork"));
    }

    private static boolean segment(String value) {
        return SEGMENT.matcher(value).matches() && !value.equals(".") && !value.equals("..");
    }

    private static boolean flag(JsonNode row, String field) {
        JsonNode value = row.path(field);
        if (!value.isBoolean()) {
            throw malformed();
        }
        return value.asBoolean();
    }

    private static Long totalCount(HttpHeaders headers) {
        var counts = headers.getOrEmpty("X-Total-Count");
        if (counts.isEmpty()) {
            return null;
        }
        if (counts.size() != 1 || !counts.getFirst().matches("[0-9]+")) {
            throw malformed();
        }
        try {
            return Long.valueOf(counts.getFirst());
        } catch (NumberFormatException e) {
            throw malformed();
        }
    }

    private static boolean hasNext(HttpHeaders headers, int page, boolean fallback) {
        boolean next = false;
        boolean pagination = false;
        Integer last = null;
        for (String header : headers.getOrEmpty(HttpHeaders.LINK)) {
            for (String part : header.split(",", -1)) {
                var link = LINK.matcher(part.strip());
                if (!link.matches()) {
                    throw malformed();
                }
                switch (link.group(2)) {
                    case "next" -> {
                        if (next || pageNumber(link.group(1)) != page + 1) {
                            throw malformed();
                        }
                        next = true;
                    }
                    case "last" -> {
                        if (last != null) {
                            throw malformed();
                        }
                        last = pageNumber(link.group(1));
                    }
                    case "first", "prev" -> { }
                    default -> { continue; }
                }
                pagination = true;
            }
        }
        if (last != null && (last < page || next != (last > page))) {
            throw malformed();
        }
        return pagination ? next : fallback;
    }

    // Only inspect the advertised page number. The URL itself is never used for a request.
    private static int pageNumber(String target) {
        try {
            String query = URI.create(target).getRawQuery();
            if (query == null) {
                throw malformed();
            }
            Integer page = null;
            for (String field : query.split("&")) {
                if (field.startsWith("page=")) {
                    if (page != null || !field.matches("page=[1-9][0-9]*")) {
                        throw malformed();
                    }
                    page = Integer.parseInt(field.substring(5));
                }
            }
            if (page == null) {
                throw malformed();
            }
            return page;
        } catch (IllegalArgumentException e) {
            throw malformed();
        }
    }

    private static SourceClientException malformed() {
        return SourceProviderHttpExchange.malformed("Invalid Gitea organization inventory", null);
    }
}
