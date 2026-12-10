package kz.kazdream.archmind.settings.application;

import java.time.Duration;
import java.util.Map;
import kz.kazdream.archmind.settings.application.port.out.LlmProviderDefinition;

public record ResolvedLlmSettings(
        LlmProviderDefinition provider,
        Map<String, Object> values,
        Map<String, String> secrets) {

    public ResolvedLlmSettings {
        values = Map.copyOf(values);
        secrets = Map.copyOf(secrets);
    }

    public String text(String key) {
        Object value = values.get(key);
        return value == null ? "" : value.toString().strip();
    }

    public String secret(String key) {
        return secrets.getOrDefault(key, "");
    }

    public int integer(String key) {
        Object value = values.get(key);
        if (value instanceof Number number) {
            return number.intValue();
        }
        return Integer.parseInt(value.toString());
    }

    public boolean bool(String key) {
        Object value = values.get(key);
        return value instanceof Boolean bool ? bool : Boolean.parseBoolean(String.valueOf(value));
    }

    public Duration timeout() {
        return Duration.ofSeconds(integer("timeoutSeconds"));
    }

    @Override
    public String toString() {
        return "ResolvedLlmSettings[provider=" + provider.id()
                + ", values=" + values.keySet() + ", secrets=<redacted>]";
    }
}

