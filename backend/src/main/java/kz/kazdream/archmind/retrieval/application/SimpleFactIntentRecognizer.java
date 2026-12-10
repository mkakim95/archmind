package kz.kazdream.archmind.retrieval.application;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@org.springframework.stereotype.Component
final class SimpleFactIntentRecognizer implements RetrievalIntentAdapter {

    private static final Pattern QUOTED = Pattern.compile("[`\"']([^`\"']+)[`\"']");
    private static final Pattern CONSUMER = Pattern.compile(
            "(?i)\\b(?:consume|consumes|consumer|consumers)\\b\\s+(?:from\\s+)?(?:(?:topic|event)\\s+)?([^?]+)");
    private static final Pattern PRODUCER = Pattern.compile(
            "(?i)\\b(?:produce|produces|producer|producers|publish|publishes)\\b\\s+(?:to\\s+)?(?:(?:topic|event)\\s+)?([^?]+)");
    private static final Pattern READER = Pattern.compile(
            "(?i)\\b(?:read|reads|reader|readers)\\b\\s+(?:from\\s+)?(?:table\\s+)?([^?]+)");
    private static final Pattern WRITER = Pattern.compile(
            "(?i)\\b(?:write|writes|writer|writers)\\b\\s+(?:to\\s+)?(?:table\\s+)?([^?]+)");
    private static final Pattern API = Pattern.compile(
            "(?i)\\b(?:expose|exposes|serve|serves)\\b\\s+(?:the\\s+)?(?:(?:api|endpoint)\\s+)?([^?]+)");
    private static final Pattern CALLER = Pattern.compile(
            "(?i)\\b(?:call|calls|caller|callers)\\b\\s+(?:the\\s+)?(?:(?:api|endpoint)\\s+)?([^?]+)");

    Optional<StructuredFactIntent> recognize(String query) {
        String lower = query.toLowerCase(Locale.ROOT);
        if (!(lower.contains("who") || lower.contains("which") || lower.contains("what service"))) {
            return Optional.empty();
        }
        return match(query, CONSUMER, StructuredFactIntent.Kind.KAFKA_CONSUMER)
                .or(() -> match(query, PRODUCER, StructuredFactIntent.Kind.KAFKA_PRODUCER))
                .or(() -> match(query, READER, StructuredFactIntent.Kind.TABLE_READER))
                .or(() -> match(query, WRITER, StructuredFactIntent.Kind.TABLE_WRITER))
                .or(() -> match(query, API, StructuredFactIntent.Kind.API_EXPOSURE))
                .or(() -> match(query, CALLER, StructuredFactIntent.Kind.API_CALLER));
    }

    @Override
    public Optional<RetrievalIntent> detect(String query) {
        return recognize(query).map(RetrievalIntent::direct);
    }

    private static Optional<StructuredFactIntent> match(
            String query, Pattern pattern, StructuredFactIntent.Kind kind) {
        Matcher action = pattern.matcher(query);
        if (!action.find()) {
            return Optional.empty();
        }
        Matcher quoted = QUOTED.matcher(query);
        String identifier = quoted.find() ? quoted.group(1) : action.group(1);
        identifier = identifier.strip().replaceFirst("[.,;:]+$", "");
        if (identifier.toLowerCase(Locale.ROOT).startsWith("the ")) {
            identifier = identifier.substring(4).strip();
        }
        return identifier.isBlank()
                ? Optional.empty()
                : Optional.of(new StructuredFactIntent(kind, identifier));
    }
}
