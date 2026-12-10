package kz.kazdream.archmind.retrieval.application;

public record RetrievalIntent(
        Mode mode,
        StructuredFactIntent directFact,
        String seedIdentifier) {

    public RetrievalIntent {
        if (mode == null || (mode == Mode.DIRECT_FACT && directFact == null)) {
            throw new IllegalArgumentException("retrieval intent is invalid");
        }
    }

    public static RetrievalIntent direct(StructuredFactIntent fact) {
        return new RetrievalIntent(Mode.DIRECT_FACT, fact, fact.identifier());
    }

    public static RetrievalIntent flow(String identifier) {
        return new RetrievalIntent(Mode.FLOW_EXPLANATION, null, identifier);
    }

    public static RetrievalIntent general() {
        return new RetrievalIntent(Mode.GENERAL, null, null);
    }

    public enum Mode {
        DIRECT_FACT,
        FLOW_EXPLANATION,
        GENERAL
    }
}
