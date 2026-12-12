package kz.kazdream.archmind.analysis.java;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

public final class ConfigurationSecurity {

    static final String REDACTED = "[REDACTED]";
    private static final Set<String> SECRET_SEGMENTS = Set.of(
            "password", "passwd", "pwd", "secret", "token", "credential",
            "credentials", "privatekey", "private-key", "apikey", "api-key",
            "accesskey", "access-key", "clientsecret", "client-secret",
            "keystore-password", "truststore-password", "jaas");
    private static final Pattern EMBEDDED_SECRET = Pattern.compile(
            "(?is)(password|passwd|secret|token|api[_-]?key|access[_-]?key|client[_-]?secret)"
                    + "\\s*[\\\"']?\\s*[:=]\\s*[\\\"']?\\s*[^,}\\s\\\"']+");
    private static final Pattern PEM = Pattern.compile("(?s)-----BEGIN [A-Z ]*PRIVATE KEY-----");

    private ConfigurationSecurity() {}

    public static boolean secretKey(String key) {
        if (key == null) {
            return false;
        }
        String normalized = key.replaceAll("([a-z0-9])([A-Z])", "$1-$2").toLowerCase(Locale.ROOT)
                .replace('_', '-')
                .replaceAll("[^a-z0-9.-]", "");
        for (String segment : normalized.split("[.]+")) {
            String compact = segment.replace("-", "");
            if (SECRET_SEGMENTS.contains(segment) || SECRET_SEGMENTS.contains(compact)) {
                return true;
            }
            for (String token : segment.split("-")) {
                if (SECRET_SEGMENTS.contains(token)) {
                    return true;
                }
            }
        }
        return normalized.endsWith(".key") || normalized.equals("key");
    }

    public static String safeValue(String key, String value) {
        if (value == null || secretKey(key) || EMBEDDED_SECRET.matcher(value).find() || PEM.matcher(value).find()) {
            return null;
        }
        return sanitizeConnectionUrl(value.strip());
    }

    private static String sanitizeConnectionUrl(String value) {
        String candidate = value.startsWith("jdbc:") ? value.substring(5) : value;
        if (!candidate.contains("://")) {
            return value;
        }
        try {
            URI uri = new URI(candidate);
            String query = uri.getRawQuery();
            if (uri.getRawUserInfo() == null && query == null) {
                return value;
            }
            String sanitizedQuery = query == null ? null : java.util.Arrays.stream(query.split("&"))
                    .map(part -> {
                        int separator = part.indexOf('=');
                        String name = separator < 0 ? part : part.substring(0, separator);
                        return secretKey(name) ? name + "=" + REDACTED : part;
                    })
                    .reduce((left, right) -> left + "&" + right)
                    .orElse(null);
            URI sanitized = new URI(
                    uri.getScheme(),
                    uri.getRawUserInfo() == null ? null : REDACTED,
                    uri.getHost(),
                    uri.getPort(),
                    uri.getRawPath(),
                    sanitizedQuery,
                    uri.getRawFragment());
            String result = sanitized.toString();
            return value.startsWith("jdbc:") ? "jdbc:" + result : result;
        } catch (URISyntaxException ignored) {
            // A malformed URL cannot be safely stripped of embedded credentials.
            return candidate.replace("://%5BREDACTED%5D@", "://").contains("@") ? null : value;
        }
    }
}
