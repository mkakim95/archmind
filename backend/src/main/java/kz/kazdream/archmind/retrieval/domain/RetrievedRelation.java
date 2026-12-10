package kz.kazdream.archmind.retrieval.domain;

public record RetrievedRelation(
        String id,
        String type,
        String source,
        String target) {

    public RetrievedRelation {
        if (id == null || !id.matches("relation:[0-9a-f-]{36}")
                || type == null || type.isBlank()
                || source == null || source.isBlank()
                || target == null || target.isBlank()) {
            throw new IllegalArgumentException("retrieved relation is invalid");
        }
    }
}
