package kz.kazdream.archmind.retrieval.application;

import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

@Component
final class RussianFlowIntentRecognizer implements RetrievalIntentAdapter {

    private static final Pattern FLOW = Pattern.compile(
            "(?iuU)\\b(?:поток|путь|цепочк[аиу]?|после|происходит|связаны|работают вместе|через)\\b");

    @Override
    public Optional<RetrievalIntent> detect(String query) {
        return FLOW.matcher(query).find()
                ? Optional.of(RetrievalIntent.flow(EnglishFlowIntentRecognizer.seed(query)))
                : Optional.empty();
    }
}
