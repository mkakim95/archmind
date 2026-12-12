package kz.kazdream.archmind.source.application.port.out;

public enum SourceFailureType {
    PROJECT_NOT_FOUND(false),
    BRANCH_NOT_FOUND(false),
    FILE_NOT_FOUND(false),
    ACCESS_DENIED(false),
    INVALID_REQUEST(false),
    MALFORMED_RESPONSE(false),
    PROVIDER_UNAVAILABLE(false),
    ADMISSION_DELAY(true),
    RATE_LIMITED(true),
    TRANSIENT_FAILURE(true);

    private final boolean retryable;

    SourceFailureType(boolean retryable) {
        this.retryable = retryable;
    }

    public boolean retryable() {
        return retryable;
    }
}
