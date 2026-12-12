package kz.kazdream.archmind.source.infrastructure.github;

import java.util.Locale;
import java.util.Optional;
import kz.kazdream.archmind.source.application.PushWebhookException;
import kz.kazdream.archmind.source.application.port.out.PushEventParser;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
public class GitHubPushEventParser implements PushEventParser {

    private static final String EMPTY_SHA = "0".repeat(40);

    private final ObjectMapper objectMapper;

    public GitHubPushEventParser(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public SourceProvider provider() {
        return SourceProvider.GITHUB;
    }

    @Override
    public Optional<ParsedPushEvent> parse(String eventType, String payload) {
        if ("ping".equals(eventType)) {
            return Optional.empty();
        }
        if (!"push".equals(eventType)) {
            throw new PushWebhookException(
                    "UNSUPPORTED_EVENT_TYPE", "Only GitHub push events are supported");
        }
        JsonNode root = readTree(payload);

        long repositoryId = root.path("repository").path("id").asLong(0);
        String ref = text(root, "ref");
        String before = text(root, "before");
        String after = text(root, "after");
        if (repositoryId <= 0 || ref == null || before == null || after == null) {
            throw new PushWebhookException(
                    "MALFORMED_PUSH_EVENT",
                    "Push event must include repository.id, ref, before, and after");
        }
        if (!ref.startsWith("refs/heads/")) {
            return Optional.empty();
        }
        if (root.path("deleted").asBoolean(false) || EMPTY_SHA.equals(after)) {
            return Optional.empty();
        }
        validateCommitSha(before);
        validateCommitSha(after);
        return Optional.of(new ParsedPushEvent(
                repositoryId, ref.substring("refs/heads/".length()), before, after, root.path("forced").asBoolean(false)));
    }

    private JsonNode readTree(String payload) {
        if (payload == null || payload.isBlank()) {
            throw new PushWebhookException("MALFORMED_PUSH_EVENT", "Push event payload must not be empty");
        }
        try {
            JsonNode root = objectMapper.readTree(payload);
            if (root == null || !root.isObject()) {
                throw new PushWebhookException(
                        "MALFORMED_PUSH_EVENT", "Push event payload must be a JSON object");
            }
            return root;
        } catch (JacksonException exception) {
            throw new PushWebhookException(
                    "MALFORMED_PUSH_EVENT", "Push event payload is not valid JSON", exception);
        }
    }

    private static String text(JsonNode root, String field) {
        JsonNode value = root.path(field);
        return value.isTextual() && !value.asText().isBlank() ? value.asText() : null;
    }

    private static void validateCommitSha(String value) {
        if (!value.toLowerCase(Locale.ROOT).matches("[0-9a-f]{40}([0-9a-f]{24})?")) {
            throw new PushWebhookException(
                    "MALFORMED_PUSH_EVENT", "Push event contains an invalid commit identity");
        }
    }
}
