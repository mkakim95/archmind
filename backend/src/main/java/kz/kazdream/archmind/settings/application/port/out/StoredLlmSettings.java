package kz.kazdream.archmind.settings.application.port.out;

import java.time.Instant;
import java.util.Map;
import java.util.Set;

public record StoredLlmSettings(
        String providerId,
        boolean enabled,
        Map<String, Object> values,
        String encryptedSecrets,
        Set<String> secretKeys,
        long version,
        Instant updatedAt) {

    public StoredLlmSettings {
        values = values == null ? Map.of() : Map.copyOf(values);
        secretKeys = secretKeys == null ? Set.of() : Set.copyOf(secretKeys);
    }

    @Override
    public String toString() {
        return "StoredLlmSettings[providerId=" + providerId + ", enabled=" + enabled
                + ", values=" + values.keySet() + ", encryptedSecrets=<redacted>, secretKeys="
                + secretKeys + ", version=" + version + ", updatedAt=" + updatedAt + "]";
    }
}

