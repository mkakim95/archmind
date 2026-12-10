package kz.kazdream.archmind.settings.infrastructure.provider;

import java.util.Objects;
import kz.kazdream.archmind.settings.application.ResolvedLlmSettings;

public record OpenAiCompatibleRequestHeader(
        String name,
        String settingsKey,
        String fixedValue) {

    public OpenAiCompatibleRequestHeader {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("header name must not be blank");
        }
        boolean hasSettingsKey = settingsKey != null && !settingsKey.isBlank();
        boolean hasFixedValue = fixedValue != null && !fixedValue.isBlank();
        if (hasSettingsKey == hasFixedValue) {
            throw new IllegalArgumentException(
                    "exactly one header value source must be configured");
        }
    }

    public static OpenAiCompatibleRequestHeader fromSetting(String name, String settingsKey) {
        return new OpenAiCompatibleRequestHeader(
                name,
                Objects.requireNonNull(settingsKey, "settingsKey"),
                null);
    }

    public static OpenAiCompatibleRequestHeader fixed(String name, String value) {
        return new OpenAiCompatibleRequestHeader(
                name,
                null,
                Objects.requireNonNull(value, "value"));
    }

    String resolve(ResolvedLlmSettings settings) {
        return settingsKey == null ? fixedValue : settings.text(settingsKey);
    }
}
