package kz.kazdream.archmind.settings.application;

import java.util.Map;

public final class LlmSettingsException extends RuntimeException {

    private final String code;
    private final int status;
    private final Map<String, String> fieldErrors;

    public LlmSettingsException(String code, int status, String message) {
        this(code, status, message, Map.of(), null);
    }

    public LlmSettingsException(
            String code,
            int status,
            String message,
            Map<String, String> fieldErrors) {
        this(code, status, message, fieldErrors, null);
    }

    public LlmSettingsException(
            String code,
            int status,
            String message,
            Map<String, String> fieldErrors,
            Throwable cause) {
        super(message, cause);
        this.code = code;
        this.status = status;
        this.fieldErrors = fieldErrors == null ? Map.of() : Map.copyOf(fieldErrors);
    }

    public String code() {
        return code;
    }

    public int status() {
        return status;
    }

    public Map<String, String> fieldErrors() {
        return fieldErrors;
    }
}

