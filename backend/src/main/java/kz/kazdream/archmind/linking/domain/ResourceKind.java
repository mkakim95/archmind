package kz.kazdream.archmind.linking.domain;

/** Open resource kind supplied by an architecture capability adapter. */
public record ResourceKind(String value) {

    public ResourceKind {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("resource kind must not be blank");
        }
        value = value.strip();
    }
}
