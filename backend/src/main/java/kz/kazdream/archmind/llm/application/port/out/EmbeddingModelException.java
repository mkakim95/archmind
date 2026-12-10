package kz.kazdream.archmind.llm.application.port.out;

public final class EmbeddingModelException extends RuntimeException {

    private final boolean retryable;

    public EmbeddingModelException(String message, boolean retryable) {
        super(message);
        this.retryable = retryable;
    }

    public EmbeddingModelException(String message, boolean retryable, Throwable cause) {
        super(message, cause);
        this.retryable = retryable;
    }

    public boolean retryable() {
        return retryable;
    }
}

