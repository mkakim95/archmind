package kz.kazdream.archmind.settings.domain;

import java.util.List;

public record LlmProviderField(
        String key,
        String label,
        String hint,
        LlmFieldKind kind,
        boolean required,
        boolean secret,
        Object defaultValue,
        String placeholder,
        Double min,
        Double max,
        Double step,
        List<LlmFieldOption> options,
        List<LlmFieldConstraint> constraints) {

    public LlmProviderField {
        options = options == null ? List.of() : List.copyOf(options);
        constraints = constraints == null ? List.of() : List.copyOf(constraints);
    }
}
