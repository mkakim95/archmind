package kz.kazdream.archmind.source.domain;

import java.util.Locale;

final class SourceValues {

    private SourceValues() {}

    static String required(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value.trim();
    }

    static String branch(String value) {
        String branch = required(value, "branch");
        if (branch.startsWith("refs/heads/")) {
            branch = branch.substring("refs/heads/".length());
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
        if (branch.length() > 255 || invalid) {
            throw new IllegalArgumentException("branch is invalid");
        }
        return branch;
    }

    static String commitSha(String value, boolean allowZero, String field) {
        if (value == null && allowZero) {
            return null;
        }
        String sha = required(value, field).toLowerCase(Locale.ROOT);
        if (allowZero && (sha.equals("0".repeat(40)) || sha.equals("0".repeat(64)))) {
            return null;
        }
        if (!allowZero && (sha.equals("0".repeat(40)) || sha.equals("0".repeat(64)))) {
            throw new IllegalArgumentException(field + " must identify an existing commit");
        }
        if (!sha.matches("[0-9a-f]{40}([0-9a-f]{24})?")) {
            throw new IllegalArgumentException(field + " must be a SHA-1 or SHA-256 value");
        }
        return sha;
    }

    static String repositoryPath(String value, String field) {
        String path = required(value, field);
        if (path.startsWith("/") || path.contains("\\") || path.matches("(^|.*/)\\.\\.(/.*|$)")) {
            throw new IllegalArgumentException(field + " is not a safe repository-relative path");
        }
        return path;
    }

    static String optionalHeader(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String header = value.trim();
        if (header.length() > 200 || header.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("delivery header is invalid");
        }
        return header;
    }
}
