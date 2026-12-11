package kz.kazdream.archmind.retrieval.application;

import java.util.Comparator;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public final class RetrievalIntentRegistry {

    private final List<RetrievalIntentAdapter> adapters;

    public RetrievalIntentRegistry(List<RetrievalIntentAdapter> adapters) {
        this.adapters = List.copyOf(adapters);
    }

    public RetrievalIntent recognize(String query) {
        return recognize(query, null);
    }

    RetrievalIntent recognize(String query, StructuredFactIntent.Kind excluded) {
        return adapters.stream()
                .map(adapter -> adapter.detect(query))
                .flatMap(java.util.Optional::stream)
                .filter(intent -> intent.directFact() == null || intent.directFact().kind() != excluded)
                .sorted(Comparator.comparingInt(RetrievalIntentRegistry::priority))
                .findFirst()
                .orElseGet(RetrievalIntent::general);
    }

    static RetrievalIntentRegistry defaults() {
        return new RetrievalIntentRegistry(List.of(
                new MessageOperationIntentRecognizer(),
                new SimpleFactIntentRecognizer(),
                new RussianFactIntentRecognizer(),
                new EnglishFlowIntentRecognizer(),
                new RussianFlowIntentRecognizer()));
    }

    private static int priority(RetrievalIntent intent) {
        return switch (intent.mode()) {
            case DIRECT_FACT -> intent.directFact().kind() == StructuredFactIntent.Kind.MESSAGE_OPERATION ? -1 : 0;
            case FLOW_EXPLANATION -> 1;
            case GENERAL -> 2;
        };
    }
}
