package kz.kazdream.archmind.source.infrastructure.web;

public final class WebhookAuthenticationException extends RuntimeException {

    private final String code;
    private final boolean configurationError;

    public WebhookAuthenticationException(String code, String message, boolean configurationError) {
        super(message);
        this.code = code;
        this.configurationError = configurationError;
    }

    public String code() {
        return code;
    }

    public boolean configurationError() {
        return configurationError;
    }
}
