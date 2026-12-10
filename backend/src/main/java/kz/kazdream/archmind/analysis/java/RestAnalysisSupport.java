package kz.kazdream.archmind.analysis.java;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import kz.kazdream.archmind.analysis.support.AnalysisEvidence;
import kz.kazdream.archmind.analysis.support.AnalysisKeys;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedEvidence;

final class RestAnalysisSupport {

    private RestAnalysisSupport() {}

    static String normalizePath(String value) {
        if (value == null || value.isBlank()) {
            return "/";
        }
        String path = value.trim();
        int query = path.indexOf('?');
        if (query >= 0) {
            path = path.substring(0, query);
        }
        if (!path.startsWith("/")) {
            path = "/" + path;
        }
        path = path.replaceAll("/{2,}", "/");
        if (path.length() > 1 && path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        return path;
    }

    static String combinePaths(String classPath, String methodPath) {
        String left = normalizePath(classPath);
        String right = normalizePath(methodPath);
        if ("/".equals(left)) {
            return right;
        }
        if ("/".equals(right)) {
            return left;
        }
        return normalizePath(left + "/" + right.substring(1));
    }

    static boolean containsPlaceholder(String value) {
        return value != null && (value.contains("${") || value.contains("#{"));
    }

    static String endpointKey(String method, String path) {
        return boundedKey("api:", method.toUpperCase(Locale.ROOT) + ":" + normalizePath(path));
    }

    static String boundedKey(String prefix, String semanticIdentity) {
        return AnalysisKeys.boundedKey(prefix, semanticIdentity);
    }

    static String displayName(String value) {
        return AnalysisKeys.displayName(value);
    }

    static String qualifiedUrl(String baseUrl, String path) {
        if (path == null) {
            return baseUrl;
        }
        if (isAbsoluteUrl(path)) {
            return path;
        }
        if (baseUrl == null || baseUrl.isBlank()) {
            return path;
        }
        return baseUrl.replaceAll("/+$", "") + "/" + path.replaceAll("^/+", "");
    }

    static boolean isAbsoluteUrl(String value) {
        if (value == null) {
            return false;
        }
        return value.startsWith("http://") || value.startsWith("https://");
    }

    static String targetIdentity(String targetOrUrl) {
        if (targetOrUrl == null || targetOrUrl.isBlank() || containsPlaceholder(targetOrUrl)) {
            return null;
        }
        if (!isAbsoluteUrl(targetOrUrl)) {
            return targetOrUrl.trim();
        }
        try {
            return new URI(targetOrUrl).getHost();
        } catch (URISyntaxException exception) {
            int scheme = targetOrUrl.indexOf("://");
            int authorityStart = scheme + 3;
            int pathStart = targetOrUrl.indexOf('/', authorityStart);
            String authority = pathStart < 0
                    ? targetOrUrl.substring(authorityStart)
                    : targetOrUrl.substring(authorityStart, pathStart);
            int port = authority.indexOf(':');
            return (port < 0 ? authority : authority.substring(0, port)).strip();
        }
    }

    static String pathFromTarget(String targetOrUrl) {
        if (targetOrUrl == null || targetOrUrl.isBlank()) {
            return "/";
        }
        if (!isAbsoluteUrl(targetOrUrl)) {
            return normalizePath(targetOrUrl);
        }
        try {
            return normalizePath(new URI(targetOrUrl).getPath());
        } catch (URISyntaxException exception) {
            int scheme = targetOrUrl.indexOf("://");
            int pathStart = targetOrUrl.indexOf('/', scheme + 3);
            return pathStart < 0 ? "/" : normalizePath(targetOrUrl.substring(pathStart));
        }
    }

    static AnalyzedEvidence evidence(
            String analyzerName,
            String analyzerVersion,
            String filePath,
            int startLine,
            int endLine,
            double confidence,
            String discriminator) {
        return AnalysisEvidence.forFile(
                analyzerName,
                analyzerVersion,
                filePath,
                startLine,
                endLine,
                confidence,
                discriminator);
    }

    static String simpleSchemaType(Object schemaValue) {
        if (!(schemaValue instanceof Map<?, ?> schema)) {
            return null;
        }
        Object reference = schema.get("$ref");
        if (reference instanceof String ref && !ref.isBlank()) {
            int separator = ref.lastIndexOf('/');
            return separator >= 0 ? ref.substring(separator + 1) : ref;
        }
        String type = string(schema.get("type"));
        if ("array".equals(type)) {
            String itemType = simpleSchemaType(schema.get("items"));
            return itemType == null ? "array" : "List<" + itemType + ">";
        }
        return type;
    }

    static String string(Object value) {
        return value instanceof String string && !string.isBlank() ? string : null;
    }

    static List<String> strings(Object value) {
        List<String> values = new ArrayList<>();
        if (value instanceof List<?> list) {
            list.stream().map(RestAnalysisSupport::string).filter(Objects::nonNull).forEach(values::add);
        } else {
            String single = string(value);
            if (single != null) {
                values.add(single);
            }
        }
        return List.copyOf(values);
    }
}
