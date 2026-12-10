package kz.kazdream.archmind.settings.application.port.out;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.TreeSet;
import kz.kazdream.archmind.settings.domain.LlmProviderCapability;
import kz.kazdream.archmind.settings.domain.LlmProviderField;

public record LlmProviderDefinition(
        String id,
        LlmApiProtocol protocol,
        LlmProviderCapability capability,
        Set<String> legacyValueKeys) {

    public LlmProviderDefinition(
            String id,
            LlmApiProtocol protocol,
            LlmProviderCapability capability) {
        this(id, protocol, capability, Set.of());
    }

    public LlmProviderDefinition {
        Set<String> suppliedLegacyValueKeys =
                legacyValueKeys == null ? Set.of() : legacyValueKeys;
        if (suppliedLegacyValueKeys.stream().anyMatch(key -> key == null || key.isBlank())) {
            throw new IllegalArgumentException("legacy value keys must not be blank");
        }
        legacyValueKeys = Collections.unmodifiableSet(new TreeSet<>(suppliedLegacyValueKeys));
        Set<String> activeKeys = new HashSet<>(
                capability.fields().stream().map(LlmProviderField::key).toList());
        activeKeys.retainAll(legacyValueKeys);
        if (!activeKeys.isEmpty()) {
            throw new IllegalArgumentException(
                    "legacy value keys must not overlap active fields: " + activeKeys);
        }
    }
}
