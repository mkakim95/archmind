package kz.kazdream.archmind.retrieval.application;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

@Component
final class EnglishFlowIntentRecognizer implements RetrievalIntentAdapter {

    private static final Pattern FLOW = Pattern.compile(
            "(?i)\\b(?:flow|path|trace|after|happens|work together|connected|through)\\b");

    @Override
    public Optional<RetrievalIntent> detect(String query) {
        return FLOW.matcher(query).find()
                ? Optional.of(RetrievalIntent.flow(seed(query)))
                : Optional.empty();
    }

    static String seed(String query) {
        Matcher quoted = Pattern.compile("[`\"']([^`\"']+)[`\"']").matcher(query);
        if (quoted.find()) {
            return quoted.group(1).strip();
        }
        Matcher identifier = Pattern.compile(
                "(?i)(/[a-z0-9_./{}-]+|[a-z0-9_-]+(?:\\.[a-z0-9_.-]+)+)").matcher(query);
        return identifier.find() ? identifier.group(1) : null;
    }
}
