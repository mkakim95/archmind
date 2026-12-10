package kz.kazdream.archmind.linking.domain;

public enum PathAvailability {
    READY,
    NOT_BUILT,
    REINDEX_REQUIRED,
    PENDING,
    FAILED,
    SELECTION_TOO_NARROW,
    NO_CONFIRMED_PATH;

    public static PathAvailability fromProjection(ProjectionAvailability availability) {
        if (availability == null) {
            throw new IllegalArgumentException("projection availability is required");
        }
        return switch (availability) {
            case READY -> READY;
            case NOT_BUILT -> NOT_BUILT;
            case REINDEX_REQUIRED -> REINDEX_REQUIRED;
            case PENDING -> PENDING;
            case FAILED -> FAILED;
        };
    }
}
