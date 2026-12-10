package kz.kazdream.archmind.analysis.java;

import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

final class TechnologyDetectionSupport {

    private static final int MAX_EXACT_VERSION_LENGTH = 80;
    private static final Pattern EXACT_VERSION =
            Pattern.compile("[0-9][A-Za-z0-9]*(?:[._-][A-Za-z0-9]+)*");
    private static final Set<String> EXCLUDED_PATH_SEGMENTS = Set.of(
            "target",
            "build",
            "out",
            "dist",
            "bin",
            "generated",
            "generated-sources",
            "generated-test-sources",
            "vendor",
            "vendors",
            "node_modules",
            ".gradle",
            ".build",
            "obj",
            "third_party",
            "third-party",
            ".venv",
            "venv",
            "site-packages",
            "pods",
            "carthage");
    private static final Set<String> SOURCE_NAMESPACE_SEGMENTS =
            Set.of("src", "source", "sources", "cmd", "lib");

    private TechnologyDetectionSupport() {}

    static boolean excludedPath(String path) {
        String normalized = path.replace('\\', '/').toLowerCase(Locale.ROOT);
        String[] segments = normalized.split("/");
        for (int index = 0; index < segments.length; index++) {
            String segment = segments[index];
            if ("build".equals(segment) && insideSourceNamespace(segments, index)) {
                continue;
            }
            if (EXCLUDED_PATH_SEGMENTS.contains(segment)) {
                return true;
            }
        }
        return false;
    }

    private static boolean insideSourceNamespace(String[] segments, int excludedIndex) {
        for (int index = 0; index < excludedIndex; index++) {
            if (SOURCE_NAMESPACE_SEGMENTS.contains(segments[index])) {
                return true;
            }
        }
        return false;
    }

    static String baseName(String path) {
        String normalized = path.replace('\\', '/');
        int separator = normalized.lastIndexOf('/');
        return normalized.substring(separator + 1);
    }

    static Optional<String> exactVersion(String rawValue) {
        if (rawValue == null) {
            return Optional.empty();
        }
        String value = rawValue.strip();
        if (value.length() > MAX_EXACT_VERSION_LENGTH
                || value.equalsIgnoreCase("latest")
                || value.equalsIgnoreCase("release")
                || value.equalsIgnoreCase("latest.release")
                || !EXACT_VERSION.matcher(value).matches()) {
            return Optional.empty();
        }
        return Optional.of(value);
    }

    static int lineAt(String content, int offset) {
        if (offset <= 0) {
            return 1;
        }
        int line = 1;
        int limit = Math.min(offset, content.length());
        for (int index = 0; index < limit; index++) {
            if (content.charAt(index) == '\n') {
                line++;
            }
        }
        return line;
    }
}
