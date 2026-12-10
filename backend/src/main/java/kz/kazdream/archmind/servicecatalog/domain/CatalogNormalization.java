package kz.kazdream.archmind.servicecatalog.domain;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import kz.kazdream.archmind.source.domain.SourceProvider;

final class CatalogNormalization {

    private static final Pattern SCP_STYLE_REPOSITORY =
            Pattern.compile("^(?<user>[A-Za-z0-9._-]+)@(?<host>[A-Za-z0-9.-]+):(?<path>[^\\s]+)$");

    private CatalogNormalization() {}

    static String serviceName(String value) {
        String name = required(value, "name").replaceAll("\\s+", " ");
        if (name.length() > 255) {
            throw invalid("name must contain at most 255 characters");
        }
        return name;
    }

    static String serviceKey(String value) {
        String key = serviceName(value).toLowerCase(Locale.ROOT);
        if (key.length() > 200) {
            throw invalid("normalized name must contain at most 200 characters");
        }
        return key;
    }

    static String groupName(String value) {
        String name = required(value, "name").replaceAll("\\s+", " ");
        if (name.length() > 255) {
            throw invalid("name must contain at most 255 characters");
        }
        return name;
    }

    /**
     * Builds the path segment of a group. Letters and digits of any script are
     * kept so groups can be named in the operator's own language.
     */
    static String groupSlug(String value) {
        String slug = groupName(value)
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}]+", "-")
                .replaceAll("^-+|-+$", "");
        if (slug.isEmpty()) {
            throw invalid("name must contain at least one letter or digit");
        }
        if (slug.length() > 200) {
            throw invalid("normalized name must contain at most 200 characters");
        }
        return slug;
    }

    static SourceProvider provider(String value) {
        try {
            return SourceProvider.of(required(value, "provider"));
        } catch (IllegalArgumentException exception) {
            throw invalid("provider must be one of GITLAB, GITHUB, GITEA");
        }
    }

    static String repositoryUrl(String value) {
        String repositoryUrl = required(value, "repositoryUrl");
        Matcher scpMatcher = SCP_STYLE_REPOSITORY.matcher(repositoryUrl);
        if (scpMatcher.matches()) {
            String path = trimTrailingSlashes(scpMatcher.group("path"));
            if (path.equals("/")) {
                throw invalid("repositoryUrl must include a repository path");
            }
            return scpMatcher.group("user") + "@"
                    + scpMatcher.group("host").toLowerCase(Locale.ROOT) + ":"
                    + path;
        }

        try {
            URI uri = new URI(repositoryUrl);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if (!(scheme.equals("http") || scheme.equals("https") || scheme.equals("ssh") || scheme.equals("git"))) {
                throw invalid("repositoryUrl must use http, https, ssh, git, or Git SCP syntax");
            }
            if (uri.getHost() == null || uri.getHost().isBlank() || uri.getPath() == null || uri.getPath().isBlank()) {
                throw invalid("repositoryUrl must include a host and repository path");
            }
            if (uri.getQuery() != null || uri.getFragment() != null) {
                throw invalid("repositoryUrl must not include query parameters or a fragment");
            }
            String userInfo = uri.getUserInfo();
            if (userInfo != null
                    && (userInfo.contains(":") || scheme.equals("http") || scheme.equals("https") || scheme.equals("git"))) {
                throw invalid("repositoryUrl must not contain credentials");
            }
            String path = trimTrailingSlashes(uri.getPath());
            if (path.equals("/")) {
                throw invalid("repositoryUrl must include a repository path");
            }
            URI normalized = new URI(
                    scheme,
                    userInfo,
                    uri.getHost().toLowerCase(Locale.ROOT),
                    uri.getPort(),
                    path,
                    null,
                    null);
            return normalized.toString();
        } catch (URISyntaxException exception) {
            throw invalid("repositoryUrl is not a valid repository URI");
        }
    }

    static long providerProjectId(long value) {
        if (value <= 0) {
            throw invalid("providerProjectId must be greater than zero");
        }
        return value;
    }

    static String branch(String value) {
        String branch = required(value, "indexedBranch");
        if (branch.startsWith("refs/heads/")) {
            branch = branch.substring("refs/heads/".length());
        }
        if (branch.length() > 255) {
            throw invalid("indexedBranch must contain at most 255 characters");
        }
        boolean invalid = branch.startsWith("-")
                || branch.startsWith(".")
                || branch.startsWith("/")
                || branch.endsWith("/")
                || branch.endsWith(".")
                || branch.endsWith(".lock")
                || branch.equals("@")
                || branch.contains("..")
                || branch.contains("//")
                || branch.contains("/.")
                || branch.contains("@{")
                || branch.matches(".*[\\p{Cntrl}\\s~^:?*\\[\\\\].*");
        if (invalid) {
            throw invalid("indexedBranch is not a valid Git branch name");
        }
        return branch;
    }

    static String commitSha(String value) {
        String sha = required(value, "commitSha").toLowerCase(Locale.ROOT);
        if (!sha.matches("[0-9a-f]{40}([0-9a-f]{24})?")) {
            throw invalid("commitSha must be a SHA-1 or SHA-256 value");
        }
        return sha;
    }

    private static String required(String value, String field) {
        if (value == null || value.isBlank()) {
            throw invalid(field + " must not be blank");
        }
        return value.trim();
    }

    private static String trimTrailingSlashes(String value) {
        String result = value;
        while (result.length() > 1 && result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }

    private static CatalogValidationException invalid(String message) {
        return new CatalogValidationException("INVALID_CATALOG_CONFIGURATION", message);
    }
}
