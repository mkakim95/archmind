package kz.kazdream.archmind.source.domain;

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Provider-independent building blocks for immutable, commit-pinned source
 * links. Each provider adapter contributes only its own blob path and line
 * anchor syntax.
 */
public final class SourceLinkFormats {

    private static final Pattern SCP_URL = Pattern.compile("^[^@]+@(?<host>[^:]+):(?<path>.+)$");

    private static final char[] HEX_DIGITS = "0123456789ABCDEF".toCharArray();

    /** RFC 3986 {@code sub-delims}. */
    private static final String SUB_DELIMITERS = "!$&'()*+,;=";

    private SourceLinkFormats() {}

    public static String commitSha(String value) {
        String sha = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        if (!sha.matches("[0-9a-f]{40}([0-9a-f]{24})?")) {
            throw new IllegalArgumentException("commitSha must be a complete SHA-1 or SHA-256 value");
        }
        return sha;
    }

    /** Web URL of the repository itself, derived from any supported clone URL syntax. */
    public static String webProjectUrl(String repositoryUrl) {
        if (repositoryUrl == null || repositoryUrl.isBlank()) {
            throw new IllegalArgumentException("repositoryUrl must not be blank");
        }
        Matcher scp = SCP_URL.matcher(repositoryUrl.trim());
        if (scp.matches()) {
            return "https://" + scp.group("host") + "/" + trimRepositorySuffix(scp.group("path"));
        }
        try {
            URI repository = new URI(repositoryUrl.trim());
            if (repository.getScheme() == null
                    || repository.getHost() == null
                    || repository.getPath() == null
                    || repository.getPath().isBlank()) {
                throw new IllegalArgumentException("repositoryUrl must include a host and project path");
            }
            int port = (repository.getScheme().equalsIgnoreCase("http")
                            || repository.getScheme().equalsIgnoreCase("https"))
                    ? repository.getPort()
                    : -1;
            URI web = new URI(
                    repository.getScheme().equalsIgnoreCase("http") ? "http" : "https",
                    null,
                    repository.getHost(),
                    port,
                    "/" + trimRepositorySuffix(repository.getPath()),
                    null,
                    null);
            return web.toString().replaceFirst("/$", "");
        } catch (URISyntaxException exception) {
            throw new IllegalArgumentException("repositoryUrl is invalid", exception);
        }
    }

    /** Repository path without the hosting namespace, for example {@code group/project}. */
    public static String repositoryPath(String repositoryUrl) {
        if (repositoryUrl == null || repositoryUrl.isBlank()) {
            throw new IllegalArgumentException("repositoryUrl must not be blank");
        }
        Matcher scp = SCP_URL.matcher(repositoryUrl.trim());
        if (scp.matches()) {
            return trimRepositorySuffix(scp.group("path"));
        }
        try {
            URI repository = new URI(repositoryUrl.trim());
            if (repository.getPath() == null || repository.getPath().isBlank()) {
                throw new IllegalArgumentException("repositoryUrl must include a project path");
            }
            return trimRepositorySuffix(repository.getPath());
        } catch (URISyntaxException exception) {
            throw new IllegalArgumentException("repositoryUrl is invalid", exception);
        }
    }

    /** Host and path identity used to compare a configured URL with a provider response. */
    public static String repositoryIdentity(String repositoryUrl) {
        if (repositoryUrl == null || repositoryUrl.isBlank()) {
            throw new IllegalArgumentException("repositoryUrl must not be blank");
        }
        Matcher scp = SCP_URL.matcher(repositoryUrl.trim());
        if (scp.matches()) {
            return identity(scp.group("host"), scp.group("path"));
        }
        try {
            URI uri = new URI(repositoryUrl.trim());
            if (uri.getHost() == null || uri.getPath() == null || uri.getScheme() == null) {
                throw new IllegalArgumentException("repository URL has no host or path");
            }
            String authority = uri.getHost();
            if ((uri.getScheme().equalsIgnoreCase("http") || uri.getScheme().equalsIgnoreCase("https"))
                    && uri.getPort() >= 0) {
                authority += ":" + uri.getPort();
            }
            return identity(authority, uri.getPath());
        } catch (URISyntaxException exception) {
            throw new IllegalArgumentException("repository URL is invalid", exception);
        }
    }

    public static String encodeRepositoryPath(String path) {
        if (path == null || path.isBlank() || path.startsWith("/") || path.contains("\\")
                || path.matches("(^|.*/)\\.\\.(/.*|$)")) {
            throw new IllegalArgumentException("path must be a safe repository-relative path");
        }
        return Arrays.stream(path.split("/", -1))
                .peek(segment -> {
                    if (segment.isBlank()) {
                        throw new IllegalArgumentException("path must not contain empty segments");
                    }
                })
                .map(SourceLinkFormats::encodePathSegment)
                .collect(Collectors.joining("/"));
    }

    /** Validates a line range and returns its inclusive end, or {@code null} when absent. */
    public static Integer effectiveEndLine(Integer startLine, Integer endLine) {
        if (startLine == null && endLine == null) {
            return null;
        }
        if (startLine == null || startLine <= 0) {
            throw new IllegalArgumentException("startLine must be greater than zero when a line range is present");
        }
        int effectiveEnd = endLine == null ? startLine : endLine;
        if (effectiveEnd < startLine) {
            throw new IllegalArgumentException("endLine must be greater than or equal to startLine");
        }
        return effectiveEnd;
    }

    /**
     * Percent-encodes one path segment per RFC 3986: every {@code pchar} except
     * the segment separator is kept verbatim, and any other byte of the UTF-8
     * encoding becomes an uppercase percent-triplet.
     */
    private static String encodePathSegment(String segment) {
        byte[] bytes = segment.getBytes(StandardCharsets.UTF_8);
        StringBuilder encoded = new StringBuilder(bytes.length);
        for (byte value : bytes) {
            char character = (char) (value & 0xFF);
            if (isPathSegmentCharacter(character)) {
                encoded.append(character);
            } else {
                encoded.append('%').append(HEX_DIGITS[(value >> 4) & 0xF]).append(HEX_DIGITS[value & 0xF]);
            }
        }
        return encoded.toString();
    }

    /** {@code pchar} without the {@code pct-encoded} production. */
    private static boolean isPathSegmentCharacter(char character) {
        return isUnreserved(character) || isSubDelimiter(character) || character == ':' || character == '@';
    }

    private static boolean isUnreserved(char character) {
        return (character >= 'a' && character <= 'z')
                || (character >= 'A' && character <= 'Z')
                || (character >= '0' && character <= '9')
                || character == '-'
                || character == '.'
                || character == '_'
                || character == '~';
    }

    private static boolean isSubDelimiter(char character) {
        return SUB_DELIMITERS.indexOf(character) >= 0;
    }

    private static String identity(String host, String path) {
        return host.toLowerCase(Locale.ROOT) + "/" + trimRepositorySuffix(path);
    }

    private static String trimRepositorySuffix(String path) {
        String value = path.replaceFirst("^/+", "").replaceFirst("/+$", "");
        return value.endsWith(".git") ? value.substring(0, value.length() - 4) : value;
    }
}
