package kz.kazdream.archmind.source.application;

public final class PushWebhookException extends RuntimeException {

    private final String code;

    public PushWebhookException(String code, String message) {
        super(message);
        this.code = code;
    }

    public PushWebhookException(String code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
