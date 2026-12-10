package kz.kazdream.archmind.settings.application;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

public record LlmSettingsCommand(
        long version,
        boolean enabled,
        String providerId,
        Map<String, Object> values,
        Map<String, String> secrets,
        Set<String> clearSecretKeys) {

    public LlmSettingsCommand {
        providerId = providerId == null ? "" : providerId.strip();
        values = values == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(values));
        secrets = secrets == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(secrets));
        clearSecretKeys = clearSecretKeys == null ? Set.of() : Set.copyOf(clearSecretKeys);
    }

    @Override
    public String toString() {
        return "LlmSettingsCommand[version=" + version + ", enabled=" + enabled
                + ", providerId=" + providerId + ", values=" + values.keySet()
                + ", secrets=<redacted>, clearSecretKeys=" + clearSecretKeys + "]";
    }
}
