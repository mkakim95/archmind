package kz.kazdream.archmind.capability.http;

import java.util.Locale;

public final class HttpTargetNormalization {

    private HttpTargetNormalization() {}

    public static String identity(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String normalized = value.strip().toLowerCase(Locale.ROOT);
        if (normalized.startsWith("[")) {
            int closing = normalized.indexOf(']');
            normalized = closing > 0 ? normalized.substring(1, closing) : normalized;
        } else {
            int port = normalized.indexOf(':');
            if (port >= 0) {
                normalized = normalized.substring(0, port);
            }
        }
        int dot = normalized.indexOf('.');
        normalized = dot >= 0 ? normalized.substring(0, dot) : normalized;
        return normalized.isBlank() ? null : normalized;
    }

    public static String compactIdentity(String value) {
        String normalized = identity(value);
        return normalized == null ? null : normalized.replaceAll("[^a-z0-9]", "");
    }

    public static String path(String value) {
        if (value == null || value.isBlank()) {
            return "/";
        }
        String normalized = value.strip();
        int query = normalized.indexOf('?');
        if (query >= 0) {
            normalized = normalized.substring(0, query);
        }
        if (!normalized.startsWith("/")) {
            normalized = "/" + normalized;
        }
        normalized = normalized.replaceAll("/{2,}", "/");
        return normalized.length() > 1 && normalized.endsWith("/")
                ? normalized.substring(0, normalized.length() - 1)
                : normalized;
    }

    public static boolean pathsMatch(String declaredEndpoint, String callPath) {
        if (declaredEndpoint == null || callPath == null) {
            return false;
        }
        String endpoint = path(declaredEndpoint);
        String call = path(callPath);
        if (endpoint.equals(call)) {
            return true;
        }
        String[] declaredSegments = endpoint.substring(1).split("/", -1);
        String[] callSegments = call.substring(1).split("/", -1);
        if (declaredSegments.length != callSegments.length) {
            return false;
        }
        for (int index = 0; index < declaredSegments.length; index++) {
            String declared = declaredSegments[index];
            if (!(declared.startsWith("{") && declared.endsWith("}"))
                    && !declared.equals(callSegments[index])) {
                return false;
            }
        }
        return true;
    }
}
