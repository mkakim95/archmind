package kz.kazdream.archmind.settings.infrastructure.web;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.Map;
import java.util.Set;
import kz.kazdream.archmind.settings.application.LlmSettingsCommand;

public record SaveLlmSettingsRequest(
        @Min(0) long version,
        boolean enabled,
        @NotBlank @Size(max = 96) String providerId,
        Map<String, Object> values,
        Map<String, String> secrets,
        Set<@NotBlank @Size(max = 96) String> clearSecretKeys) {

    LlmSettingsCommand command() {
        return new LlmSettingsCommand(
                version,
                enabled,
                providerId,
                values,
                secrets,
                clearSecretKeys);
    }

    @Override
    public String toString() {
        return "SaveLlmSettingsRequest[version=" + version + ", enabled=" + enabled
                + ", providerId=" + providerId + ", values="
                + (values == null ? Set.of() : values.keySet())
                + ", secrets=<redacted>, clearSecretKeys=" + clearSecretKeys + "]";
    }
}
