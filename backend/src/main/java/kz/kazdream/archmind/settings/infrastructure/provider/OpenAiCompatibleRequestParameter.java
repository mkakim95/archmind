package kz.kazdream.archmind.settings.infrastructure.provider;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import kz.kazdream.archmind.settings.application.ResolvedLlmSettings;

/**
 * A provider-specific chat-completions body member selected by a settings
 * value. A settings value without a mapping omits the member, leaving the
 * provider default in effect.
 */
public record OpenAiCompatibleRequestParameter(
        String name,
        String settingsKey,
        Map<String, Object> values) {

    public OpenAiCompatibleRequestParameter {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("parameter name must not be blank");
        }
        if (settingsKey == null || settingsKey.isBlank()) {
            throw new IllegalArgumentException("parameter settings key must not be blank");
        }
        values = values == null ? Map.of() : Map.copyOf(values);
        if (values.isEmpty()) {
            throw new IllegalArgumentException(
                    "parameter must map at least one settings value");
        }
    }

    public static OpenAiCompatibleRequestParameter fromSetting(
            String name,
            String settingsKey,
            Map<String, Object> values) {
        return new OpenAiCompatibleRequestParameter(
                name,
                Objects.requireNonNull(settingsKey, "settingsKey"),
                values);
    }

    Optional<Object> resolve(ResolvedLlmSettings settings) {
        return Optional.ofNullable(values.get(settings.text(settingsKey)));
    }
}
