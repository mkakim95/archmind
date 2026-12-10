package kz.kazdream.archmind.settings.domain;

import java.util.List;

public record LlmProviderCapability(
        String id,
        String displayName,
        String description,
        String documentationUrl,
        List<LlmProviderField> fields) {

    public LlmProviderCapability {
        fields = fields == null ? List.of() : List.copyOf(fields);
    }
}

