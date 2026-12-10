package kz.kazdream.archmind.indexing.application;

public class RetryableIndexingException extends RuntimeException {

    public RetryableIndexingException(String message, Throwable cause) {
        super(message, cause);
    }
}
