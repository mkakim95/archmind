package kz.kazdream.archmind.retrieval.application;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

@Component
final class RussianFactIntentRecognizer implements RetrievalIntentAdapter {

    private static final Pattern QUOTED = Pattern.compile("[`\"']([^`\"']+)[`\"']");
    private static final Pattern QUESTION = Pattern.compile(
            "(?iuU)\\b(?:кто|какой|какие|что за)\\b");
    private static final Pattern CONSUMER = Pattern.compile(
            "(?iuU)\\b(?:потребляет|слушает|консьюмит)\\b\\s*(?:топик|событие)?\\s*([^?]+)");
    private static final Pattern PRODUCER = Pattern.compile(
            "(?iuU)\\b(?:публикует|производит|отправляет)\\b\\s*(?:в\\s+)?(?:топик|событие)?\\s*([^?]+)");
    private static final Pattern READER = Pattern.compile(
            "(?iuU)\\b(?:читает|вычитывает)\\b\\s*(?:из\\s+)?(?:таблицы|таблицу)?\\s*([^?]+)");
    private static final Pattern WRITER = Pattern.compile(
            "(?iuU)\\b(?:пишет|записывает)\\b\\s*(?:в\\s+)?(?:таблицу|таблицы)?\\s*([^?]+)");
    private static final Pattern EXPOSURE = Pattern.compile(
            "(?iuU)\\b(?:предоставляет|экспонирует|обслуживает)\\b\\s*(?:api|endpoint|эндпоинт)?\\s*([^?]+)");
    private static final Pattern CALLER = Pattern.compile(
            "(?iuU)\\b(?:вызывает|обращается к)\\b\\s*(?:api|endpoint|эндпоинт)?\\s*([^?]+)");

    @Override
    public Optional<RetrievalIntent> detect(String query) {
        if (!QUESTION.matcher(query).find()) {
            return Optional.empty();
        }
        return match(query, CONSUMER, StructuredFactIntent.Kind.KAFKA_CONSUMER)
                .or(() -> match(query, PRODUCER, StructuredFactIntent.Kind.KAFKA_PRODUCER))
                .or(() -> match(query, READER, StructuredFactIntent.Kind.TABLE_READER))
                .or(() -> match(query, WRITER, StructuredFactIntent.Kind.TABLE_WRITER))
                .or(() -> match(query, EXPOSURE, StructuredFactIntent.Kind.API_EXPOSURE))
                .or(() -> match(query, CALLER, StructuredFactIntent.Kind.API_CALLER))
                .map(RetrievalIntent::direct);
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
        return identifier.isBlank()
                ? Optional.empty()
                : Optional.of(new StructuredFactIntent(kind, identifier));
    }
}
