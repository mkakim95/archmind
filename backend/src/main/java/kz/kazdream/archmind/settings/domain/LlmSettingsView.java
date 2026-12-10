package kz.kazdream.archmind.settings.domain;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

public record LlmSettingsView(
        boolean configured,
        boolean enabled,
        String providerId,
        Map<String, Object> values,
        Set<String> configuredSecretKeys,
        LlmSettingsStatus status,
        long version,
        Instant updatedAt,
        boolean secretStorageAvailable,
        String writeProtection,
        List<LlmProviderCapability> providers) {

    public LlmSettingsView {
        values = values == null ? Map.of() : Map.copyOf(values);
        configuredSecretKeys = configuredSecretKeys == null
                ? Set.of()
                : Set.copyOf(configuredSecretKeys);
        providers = providers == null ? List.of() : List.copyOf(providers);
    }
}

