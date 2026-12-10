package kz.kazdream.archmind.knowledge.domain;

final class DomainValidation {

    private DomainValidation() {}

    static String requiredText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value;
    }

    static String jsonObject(String value, String field) {
        String json = requiredText(value, field).trim();
        if (!json.startsWith("{") || !json.endsWith("}")) {
            throw new IllegalArgumentException(field + " must be a JSON object");
        }
        return json;
    }

    static String gitSha(String value) {
        String sha = requiredText(value, "commitSha");
        if (!sha.matches("[0-9a-f]{40}([0-9a-f]{24})?")) {
            throw new IllegalArgumentException("commitSha must be a lowercase SHA-1 or SHA-256");
        }
        return sha;
    }

    static String sha256(String value, String field) {
        String hash = requiredText(value, field);
        if (!hash.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException(field + " must be a lowercase SHA-256");
        }
        return hash;
    }
}
