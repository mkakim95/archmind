package kz.kazdream.archmind.settings.infrastructure.provider;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import kz.kazdream.archmind.settings.application.port.out.LlmApiProtocol;
import kz.kazdream.archmind.settings.application.port.out.LlmProviderDefinition;
import kz.kazdream.archmind.settings.domain.LlmFieldConstraint;
import kz.kazdream.archmind.settings.domain.LlmFieldKind;
import kz.kazdream.archmind.settings.domain.LlmFieldOption;
import kz.kazdream.archmind.settings.domain.LlmProviderCapability;
import kz.kazdream.archmind.settings.domain.LlmProviderField;

final class LlmProviderFields {

    static final String MAX_COMPLETION_TOKENS = "MAX_COMPLETION_TOKENS";
    static final String MAX_TOKENS = "MAX_TOKENS";

    private static final List<LlmFieldOption> OUTPUT_FORMATS = List.of(
            new LlmFieldOption("JSON_SCHEMA", "JSON Schema"),
            new LlmFieldOption("JSON_OBJECT", "JSON object"),
            new LlmFieldOption("PROMPT_ONLY", "Prompt only"));
    private static final List<LlmFieldOption> TOKEN_LIMIT_PARAMETERS = List.of(
            new LlmFieldOption(MAX_COMPLETION_TOKENS, "max_completion_tokens"),
            new LlmFieldOption(MAX_TOKENS, "max_tokens"),
            new LlmFieldOption("OMIT", "Do not send"));

    private LlmProviderFields() {}

    static LlmProviderDefinition provider(
            String id,
            String name,
            String description,
            String documentationUrl,
            LlmApiProtocol protocol,
            List<LlmProviderField> fields) {
        return provider(
                id,
                name,
                description,
                documentationUrl,
                protocol,
                fields,
                Set.of());
    }

    static LlmProviderDefinition provider(
            String id,
            String name,
            String description,
            String documentationUrl,
            LlmApiProtocol protocol,
            List<LlmProviderField> fields,
            Set<String> legacyValueKeys) {
        return new LlmProviderDefinition(
                id,
                protocol,
                new LlmProviderCapability(
                        id,
                        name,
                        description,
                        documentationUrl,
                        fields),
                legacyValueKeys);
    }

    static List<LlmProviderField> cloudFields(
            String baseUrl,
            String outputFormat,
            String tokenLimitParameter,
            List<LlmProviderField> additionalFields) {
        List<LlmProviderField> fields = new ArrayList<>(
                compatibleFields(
                        baseUrl,
                        true,
                        outputFormat,
                        true,
                        tokenLimitParameter));
        int advancedStart = Math.max(0, fields.size() - 4);
        fields.addAll(advancedStart, additionalFields);
        return List.copyOf(fields);
    }

    static List<LlmProviderField> localFields(String baseUrl, String outputFormat) {
        List<LlmProviderField> fields = new ArrayList<>();
        fields.add(url("baseUrl", "Base URL", "Ollama server URL.", true, baseUrl, baseUrl));
        fields.add(text("model", "Model", "Installed Ollama chat model.", true, "", "model:tag"));
        fields.add(localEndpointConsent());
        fields.add(outputFormat(outputFormat));
        fields.add(number(
                "contextWindowTokens",
                "Context window",
                "Tokens available to the grounded prompt and response. Increase this if Ollama "
                        + "reports prompt truncation; larger values use more memory.",
                32768,
                2048,
                262144,
                1));
        fields.addAll(runtimeFields());
        return List.copyOf(fields);
    }

    static List<LlmProviderField> anthropicFields() {
        List<LlmProviderField> fields = new ArrayList<>();
        fields.add(url(
                "baseUrl",
                "Base URL",
                "Anthropic API root; ArchMind appends /v1/messages.",
                true,
                "https://api.anthropic.com",
                "https://api.anthropic.com"));
        fields.add(text(
                "model",
                "Model",
                "Exact Anthropic model identifier.",
                true,
                "",
                "claude-model-id"));
        fields.add(password(
                "apiKey",
                "API key",
                "Required. Leave blank to keep the configured key.",
                true));
        fields.add(booleanField(
                "externalDataSharingAccepted",
                "Allow repository context transmission",
                "Required: retrieved source excerpts will be sent to this provider.",
                true,
                false,
                LlmFieldConstraint.MUST_BE_TRUE));
        fields.add(outputFormat("PROMPT_ONLY"));
        fields.add(text(
                "anthropicVersion",
                "Anthropic API version",
                "Version header sent with every request.",
                true,
                "2023-06-01",
                "2023-06-01"));
        fields.addAll(runtimeFields());
        return List.copyOf(fields);
    }

    static List<LlmProviderField> azureFields() {
        List<LlmProviderField> fields = new ArrayList<>();
        fields.add(url(
                "baseUrl",
                "Azure endpoint",
                "Resource endpoint, for example https://resource.openai.azure.com.",
                true,
                "",
                "https://resource.openai.azure.com"));
        fields.add(text(
                "deployment",
                "Deployment",
                "Azure model deployment name.",
                true,
                "",
                "architecture-chat"));
        fields.add(text(
                "apiVersion",
                "API version",
                "Azure OpenAI REST API version.",
                true,
                "2024-10-21",
                "2024-10-21"));
        fields.add(password(
                "apiKey",
                "API key",
                "Required. Leave blank to keep the configured key.",
                true));
        fields.add(booleanField(
                "externalDataSharingAccepted",
                "Allow repository context transmission",
                "Required: retrieved source excerpts will be sent to this deployment.",
                true,
                false,
                LlmFieldConstraint.MUST_BE_TRUE));
        fields.add(outputFormat("PROMPT_ONLY"));
        fields.add(tokenLimitParameter(MAX_COMPLETION_TOKENS));
        fields.addAll(runtimeFields());
        return List.copyOf(fields);
    }

    static List<LlmProviderField> compatibleFields(
            String baseUrl,
            boolean apiKeyRequired,
            String outputFormat,
            boolean external,
            String tokenLimitParameter) {
        List<LlmProviderField> fields = new ArrayList<>();
        fields.add(url(
                "baseUrl",
                "Base URL",
                "API root; ArchMind appends /chat/completions.",
                true,
                baseUrl,
                baseUrl.isBlank() ? "https://llm.example.com/v1" : baseUrl));
        fields.add(text("model", "Model", "Exact provider model identifier.", true, "", "model-id"));
        fields.add(password(
                "apiKey",
                "API key",
                apiKeyRequired
                        ? "Required. Leave blank to keep the configured key."
                        : "Optional. Leave blank to keep the configured key.",
                apiKeyRequired));
        if (external) {
            fields.add(booleanField(
                    "externalDataSharingAccepted",
                    "Allow repository context transmission",
                    "Required: retrieved source excerpts will be sent to this provider.",
                    true,
                    false,
                    LlmFieldConstraint.MUST_BE_TRUE));
        }
        fields.add(outputFormat(outputFormat));
        fields.add(tokenLimitParameter(tokenLimitParameter));
        fields.addAll(runtimeFields());
        return List.copyOf(fields);
    }

    static List<LlmProviderField> localCompatibleFields(
            String baseUrl,
            String outputFormat) {
        List<LlmProviderField> fields = new ArrayList<>(
                compatibleFields(baseUrl, false, outputFormat, false, MAX_TOKENS));
        fields.add(3, localEndpointConsent());
        return List.copyOf(fields);
    }

    static LlmProviderField optionalText(String key, String label, String hint) {
        return text(key, label, hint, false, "", "");
    }

    static LlmProviderField select(
            String key,
            String label,
            String hint,
            String defaultValue,
            List<LlmFieldOption> options) {
        return new LlmProviderField(
                key,
                label,
                hint,
                LlmFieldKind.SELECT,
                true,
                false,
                defaultValue,
                null,
                null,
                null,
                null,
                options,
                List.of());
    }

    static LlmProviderField optionalUrl(String key, String label, String hint) {
        return url(key, label, hint, false, "", "https://example.com");
    }

    static LlmProviderField text(
            String key,
            String label,
            String hint,
            boolean required,
            String defaultValue,
            String placeholder) {
        return new LlmProviderField(
                key,
                label,
                hint,
                LlmFieldKind.TEXT,
                required,
                false,
                defaultValue,
                placeholder,
                null,
                null,
                null,
                List.of(),
                List.of());
    }

    private static LlmProviderField localEndpointConsent() {
        return booleanField(
                "externalDataSharingAccepted",
                "Allow repository context transmission",
                "Required when the server URL is not literal loopback.",
                false,
                false,
                LlmFieldConstraint.MUST_BE_TRUE_FOR_NON_LOOPBACK_BASE_URL);
    }

    private static List<LlmProviderField> runtimeFields() {
        return List.of(
                number(
                        "timeoutSeconds",
                        "Request timeout",
                        "Maximum duration of one provider request, in seconds.",
                        30,
                        1,
                        300,
                        1),
                number(
                        "maxAttempts",
                        "Maximum attempts",
                        "Total bounded attempts for retryable failures.",
                        2,
                        1,
                        5,
                        1),
                number(
                        "maxOutputTokens",
                        "Maximum output tokens",
                        "Upper bound for the structured answer.",
                        2000,
                        128,
                        16384,
                        1));
    }

    private static LlmProviderField outputFormat(String defaultValue) {
        return select(
                "outputFormat",
                "Structured output",
                "Use Prompt only if the selected model rejects response_format.",
                defaultValue,
                OUTPUT_FORMATS);
    }

    private static LlmProviderField tokenLimitParameter(String defaultValue) {
        return select(
                "tokenLimitParameter",
                "Output-token parameter",
                "Reasoning models usually require max_completion_tokens; older compatible APIs may use max_tokens.",
                defaultValue,
                TOKEN_LIMIT_PARAMETERS);
    }

    private static LlmProviderField url(
            String key,
            String label,
            String hint,
            boolean required,
            String defaultValue,
            String placeholder) {
        return new LlmProviderField(
                key,
                label,
                hint,
                LlmFieldKind.URL,
                required,
                false,
                defaultValue,
                placeholder,
                null,
                null,
                null,
                List.of(),
                List.of());
    }

    private static LlmProviderField password(
            String key,
            String label,
            String hint,
            boolean required) {
        return new LlmProviderField(
                key,
                label,
                hint,
                LlmFieldKind.PASSWORD,
                required,
                true,
                null,
                null,
                null,
                8192.0,
                null,
                List.of(),
                List.of());
    }

    private static LlmProviderField number(
            String key,
            String label,
            String hint,
            int defaultValue,
            int min,
            int max,
            int step) {
        return new LlmProviderField(
                key,
                label,
                hint,
                LlmFieldKind.NUMBER,
                true,
                false,
                defaultValue,
                null,
                (double) min,
                (double) max,
                (double) step,
                List.of(),
                List.of());
    }

    private static LlmProviderField booleanField(
            String key,
            String label,
            String hint,
            boolean required,
            boolean defaultValue,
            LlmFieldConstraint constraint) {
        return new LlmProviderField(
                key,
                label,
                hint,
                LlmFieldKind.BOOLEAN,
                required,
                false,
                defaultValue,
                null,
                null,
                null,
                null,
                List.of(),
                List.of(constraint));
    }
}
