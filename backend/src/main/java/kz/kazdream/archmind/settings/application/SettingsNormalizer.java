package kz.kazdream.archmind.settings.application;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import kz.kazdream.archmind.settings.application.port.out.LlmProviderDefinition;
import kz.kazdream.archmind.settings.domain.LlmFieldConstraint;
import kz.kazdream.archmind.settings.domain.LlmFieldKind;
import kz.kazdream.archmind.settings.domain.LlmProviderField;
import kz.kazdream.archmind.settings.infrastructure.security.ProviderEndpointPolicy;

final class SettingsNormalizer {

    private final ProviderEndpointPolicy endpointPolicy;

    SettingsNormalizer(ProviderEndpointPolicy endpointPolicy) {
        this.endpointPolicy = endpointPolicy;
    }

    Map<String, Object> normalize(
            LlmProviderDefinition provider,
            Map<String, Object> supplied,
            boolean requireComplete) {
        return normalize(provider, supplied, requireComplete, Set.of());
    }

    Map<String, Object> normalize(
            LlmProviderDefinition provider,
            Map<String, Object> supplied,
            boolean requireComplete,
            Set<String> allowedMissingFields) {
        Map<String, LlmProviderField> fields = provider.capability().fields().stream()
                .collect(Collectors.toMap(
                        LlmProviderField::key,
                        Function.identity(),
                        (first, second) -> first,
                        LinkedHashMap::new));
        Set<String> allowedValues = fields.values().stream()
                .filter(field -> !field.secret())
                .map(LlmProviderField::key)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        allowedValues.addAll(provider.legacyValueKeys());
        Map<String, String> errors = new LinkedHashMap<>();
        supplied.keySet().stream()
                .filter(key -> !allowedValues.contains(key))
                .forEach(key -> errors.put(key, "This field is not supported by the selected provider"));

        Map<String, Object> normalized = new LinkedHashMap<>();
        for (LlmProviderField field : fields.values()) {
            if (field.secret()) {
                continue;
            }
            Object raw = supplied.containsKey(field.key())
                    ? supplied.get(field.key())
                    : field.defaultValue();
            Object value = normalize(field, raw, errors);
            normalized.put(field.key(), value);
            if (requireComplete
                    && field.required()
                    && !allowedMissingFields.contains(field.key())
                    && missing(field, value)) {
                errors.putIfAbsent(field.key(), "This field is required");
            }
            boolean mustBeTrue = field.constraints().contains(LlmFieldConstraint.MUST_BE_TRUE)
                    || (field.constraints().contains(
                                    LlmFieldConstraint.MUST_BE_TRUE_FOR_NON_LOOPBACK_BASE_URL)
                            && !endpointPolicy.isLiteralLoopback(
                                    String.valueOf(normalized.getOrDefault("baseUrl", ""))));
            if (requireComplete && mustBeTrue && !Boolean.TRUE.equals(value)) {
                errors.put(
                        field.key(),
                        "Confirm that retrieved repository excerpts may be sent to this provider");
            }
        }
        String baseUrl = String.valueOf(normalized.getOrDefault("baseUrl", "")).strip();
        if (!baseUrl.isBlank()) {
            endpointPolicy.validate(provider, baseUrl);
            normalized.put("baseUrl", baseUrl.replaceAll("/+$", ""));
        }
        if (!errors.isEmpty()) {
            throw validation(errors);
        }
        return Map.copyOf(normalized);
    }

    private static Object normalize(
            LlmProviderField field,
            Object raw,
            Map<String, String> errors) {
        if (field.kind() == LlmFieldKind.NUMBER) {
            try {
                double number = raw instanceof Number value
                        ? value.doubleValue()
                        : Double.parseDouble(String.valueOf(raw));
                if (!Double.isFinite(number) || number != Math.rint(number)
                        || (field.min() != null && number < field.min())
                        || (field.max() != null && number > field.max())) {
                    throw new NumberFormatException("outside range");
                }
                return (int) number;
            } catch (RuntimeException exception) {
                errors.put(field.key(), rangeMessage(field));
                return field.defaultValue();
            }
        }
        if (field.kind() == LlmFieldKind.BOOLEAN) {
            if (raw instanceof Boolean bool) {
                return bool;
            }
            if (raw instanceof String text
                    && (text.equalsIgnoreCase("true") || text.equalsIgnoreCase("false"))) {
                return Boolean.parseBoolean(text);
            }
            errors.put(field.key(), "Enter true or false");
            return field.defaultValue();
        }
        String text = raw == null ? "" : String.valueOf(raw).strip();
        if (containsControl(text)) {
            errors.put(field.key(), "Control characters are not allowed");
        }
        int maxLength = field.kind() == LlmFieldKind.URL ? 2048 : 512;
        if (text.length() > maxLength) {
            errors.put(field.key(), "The value is too long");
        }
        if (field.kind() == LlmFieldKind.URL && !text.isBlank()) {
            try {
                URI uri = URI.create(text);
                if (uri.getScheme() == null
                        || (!uri.getScheme().equalsIgnoreCase("http")
                                && !uri.getScheme().equalsIgnoreCase("https"))
                        || uri.getHost() == null) {
                    throw new IllegalArgumentException("unsupported URL");
                }
            } catch (IllegalArgumentException exception) {
                errors.put(field.key(), "Enter a valid HTTP or HTTPS URL");
            }
        }
        if (field.kind() == LlmFieldKind.SELECT
                && field.options().stream().noneMatch(option -> option.value().equals(text))) {
            errors.put(field.key(), "Select one of the supported values");
        }
        return text;
    }

    private static boolean missing(LlmProviderField field, Object value) {
        if (field.kind() == LlmFieldKind.BOOLEAN || field.kind() == LlmFieldKind.NUMBER) {
            return value == null;
        }
        return value == null || value.toString().isBlank();
    }

    private static boolean containsControl(String value) {
        return value.chars().anyMatch(character -> character < 0x20 || character == 0x7f);
    }

    private static String rangeMessage(LlmProviderField field) {
        return "Enter a whole number from " + field.min().intValue()
                + " to " + field.max().intValue();
    }

    private static LlmSettingsException validation(Map<String, String> errors) {
        return new LlmSettingsException(
                "LLM_SETTINGS_VALIDATION_FAILED",
                400,
                "The LLM configuration is invalid",
                errors);
    }
}
