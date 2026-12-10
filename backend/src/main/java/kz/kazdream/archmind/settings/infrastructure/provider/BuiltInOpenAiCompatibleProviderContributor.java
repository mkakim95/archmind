package kz.kazdream.archmind.settings.infrastructure.provider;

import static kz.kazdream.archmind.settings.application.port.out.LlmApiProtocol.OPENAI_CHAT_COMPLETIONS;
import static kz.kazdream.archmind.settings.infrastructure.provider.LlmProviderFields.MAX_COMPLETION_TOKENS;
import static kz.kazdream.archmind.settings.infrastructure.provider.LlmProviderFields.MAX_TOKENS;
import static kz.kazdream.archmind.settings.infrastructure.provider.OpenAiCompatibleRequestHeader.fixed;
import static kz.kazdream.archmind.settings.infrastructure.provider.OpenAiCompatibleRequestHeader.fromSetting;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import kz.kazdream.archmind.settings.domain.LlmFieldOption;
import kz.kazdream.archmind.settings.domain.LlmProviderField;
import org.springframework.stereotype.Component;

@Component
final class BuiltInOpenAiCompatibleProviderContributor
        implements OpenAiCompatibleProviderContributor {

    private static final String THINKING_MODE = "thinkingMode";
    private static final List<LlmFieldOption> THINKING_MODES = List.of(
            new LlmFieldOption("DISABLED", "Disabled"),
            new LlmFieldOption("LOW", "Enabled, low effort"),
            new LlmFieldOption("HIGH", "Enabled, high effort"),
            new LlmFieldOption("MAX", "Enabled, maximum effort"),
            new LlmFieldOption("PROVIDER_DEFAULT", "Provider default"));

    private static final OpenAiCompatibleProviderProfile OPENAI = profile(
            "openai",
            MAX_COMPLETION_TOKENS,
            fromSetting("OpenAI-Organization", "organization"),
            fromSetting("OpenAI-Project", "project"));
    private static final OpenAiCompatibleProviderProfile DEEPSEEK =
            new OpenAiCompatibleProviderProfile(
                    "deepseek",
                    MAX_TOKENS,
                    List.of(),
                    List.of(OpenAiCompatibleRequestParameter.fromSetting(
                            "thinking",
                            THINKING_MODE,
                            Map.of(
                                    "DISABLED", thinking("disabled", null),
                                    "LOW", thinking("enabled", "low"),
                                    "HIGH", thinking("enabled", "high"),
                                    "MAX", thinking("enabled", "max")))));
    private static final OpenAiCompatibleProviderProfile KIMI = profile("kimi", MAX_TOKENS);
    private static final OpenAiCompatibleProviderProfile GOOGLE_GEMINI = profile(
            "google-gemini",
            MAX_TOKENS,
            fixed("x-goog-api-client", "archmind/0.1"));
    private static final OpenAiCompatibleProviderProfile MISTRAL =
            profile("mistral", MAX_TOKENS);
    private static final OpenAiCompatibleProviderProfile GROQ = profile("groq", MAX_TOKENS);
    private static final OpenAiCompatibleProviderProfile XAI = profile("xai", MAX_TOKENS);
    private static final OpenAiCompatibleProviderProfile OPENROUTER = profile(
            "openrouter",
            MAX_TOKENS,
            fromSetting("HTTP-Referer", "siteUrl"),
            fromSetting("X-OpenRouter-Title", "appName"));
    private static final OpenAiCompatibleProviderProfile TOGETHER =
            profile("together", MAX_TOKENS);
    private static final OpenAiCompatibleProviderProfile FIREWORKS =
            profile("fireworks", MAX_TOKENS);
    private static final OpenAiCompatibleProviderProfile PERPLEXITY =
            profile("perplexity", MAX_TOKENS);
    private static final OpenAiCompatibleProviderProfile LM_STUDIO =
            profile("lm-studio", MAX_TOKENS);
    private static final OpenAiCompatibleProviderProfile VLLM = profile("vllm", MAX_TOKENS);
    private static final OpenAiCompatibleProviderProfile CUSTOM =
            profile("custom-openai-compatible", MAX_TOKENS);

    @Override
    public List<OpenAiCompatibleProviderContribution> openAiCompatibleContributions() {
        return List.of(
                cloud(
                        200,
                        OPENAI,
                        "OpenAI",
                        "OpenAI Chat Completions with optional organization and project headers.",
                        "https://developers.openai.com/api/reference/resources/chat",
                        "https://api.openai.com/v1",
                        "JSON_SCHEMA",
                        List.of(
                                LlmProviderFields.optionalText(
                                        "organization",
                                        "Organization",
                                        "Optional OpenAI organization ID."),
                                LlmProviderFields.optionalText(
                                        "project",
                                        "Project",
                                        "Optional OpenAI project ID."))),
                cloud(
                        400,
                        DEEPSEEK,
                        "DeepSeek",
                        "DeepSeek's OpenAI-compatible Chat Completions API.",
                        "https://api-docs.deepseek.com/",
                        "https://api.deepseek.com",
                        "JSON_OBJECT",
                        List.of(LlmProviderFields.select(
                                THINKING_MODE,
                                "Thinking mode",
                                "Thinking models spend the output-token budget on hidden reasoning "
                                        + "before the answer. Raise the maximum output tokens before "
                                        + "enabling it.",
                                "DISABLED",
                                THINKING_MODES))),
                cloud(
                        500,
                        KIMI,
                        "Kimi / Moonshot",
                        "Moonshot Kimi through its OpenAI-compatible API.",
                        "https://platform.kimi.ai/docs/api/overview",
                        "https://api.moonshot.ai/v1",
                        "JSON_SCHEMA",
                        List.of()),
                cloud(
                        600,
                        GOOGLE_GEMINI,
                        "Google Gemini",
                        "Gemini through Google's OpenAI compatibility endpoint.",
                        "https://ai.google.dev/gemini-api/docs/openai",
                        "https://generativelanguage.googleapis.com/v1beta/openai",
                        "JSON_SCHEMA",
                        List.of()),
                cloud(
                        700,
                        MISTRAL,
                        "Mistral AI",
                        "Mistral's OpenAI-compatible Chat Completions API.",
                        "https://docs.mistral.ai/api",
                        "https://api.mistral.ai/v1",
                        "JSON_SCHEMA",
                        List.of()),
                cloud(
                        800,
                        GROQ,
                        "Groq",
                        "Low-latency hosted models through Groq's OpenAI-compatible API.",
                        "https://console.groq.com/docs/api-reference",
                        "https://api.groq.com/openai/v1",
                        "PROMPT_ONLY",
                        List.of()),
                cloud(
                        900,
                        XAI,
                        "xAI",
                        "Grok models through xAI's OpenAI-compatible API.",
                        "https://docs.x.ai/developers/rest-api-reference/inference",
                        "https://api.x.ai/v1",
                        "PROMPT_ONLY",
                        List.of()),
                cloud(
                        1000,
                        OPENROUTER,
                        "OpenRouter",
                        "A routed catalog of third-party models. Data may be sent to the selected upstream.",
                        "https://openrouter.ai/docs/quickstart",
                        "https://openrouter.ai/api/v1",
                        "PROMPT_ONLY",
                        List.of(
                                LlmProviderFields.optionalUrl(
                                        "siteUrl",
                                        "Site URL",
                                        "Optional HTTP-Referer attribution header."),
                                LlmProviderFields.optionalText(
                                        "appName",
                                        "Application name",
                                        "Optional X-OpenRouter-Title header."))),
                cloud(
                        1100,
                        TOGETHER,
                        "Together AI",
                        "Open-source and hosted models through Together's OpenAI-compatible API.",
                        "https://docs.together.ai/docs/inference/openai-compatibility",
                        "https://api.together.ai/v1",
                        "PROMPT_ONLY",
                        List.of()),
                cloud(
                        1200,
                        FIREWORKS,
                        "Fireworks AI",
                        "Hosted and custom deployments through Fireworks Chat Completions.",
                        "https://docs.fireworks.ai/api-reference/post-chatcompletions",
                        "https://api.fireworks.ai/inference/v1",
                        "PROMPT_ONLY",
                        List.of()),
                cloud(
                        1300,
                        PERPLEXITY,
                        "Perplexity",
                        "Perplexity models through its OpenAI-compatible endpoint.",
                        "https://docs.perplexity.ai/api-reference/chat-completions-post",
                        "https://api.perplexity.ai",
                        "JSON_OBJECT",
                        List.of()),
                local(
                        1500,
                        LM_STUDIO,
                        "LM Studio",
                        "A local LM Studio OpenAI-compatible server.",
                        "https://lmstudio.ai/docs/developer/openai-compat",
                        "http://localhost:1234/v1"),
                local(
                        1600,
                        VLLM,
                        "vLLM",
                        "A local vLLM OpenAI-compatible server.",
                        "https://docs.vllm.ai/en/latest/serving/openai_compatible_server.html",
                        "http://localhost:8000/v1"),
                new OpenAiCompatibleProviderContribution(
                        1700,
                        LlmProviderFields.provider(
                                CUSTOM.providerId(),
                                "Custom OpenAI-compatible",
                                "A corporate gateway or another Chat Completions-compatible endpoint.",
                                "https://developers.openai.com/api/reference/resources/chat",
                                OPENAI_CHAT_COMPLETIONS,
                                LlmProviderFields.compatibleFields(
                                        "",
                                        false,
                                        "PROMPT_ONLY",
                                        true,
                                        CUSTOM.defaultTokenLimitParameter())),
                        CUSTOM));
    }

    private static OpenAiCompatibleProviderContribution cloud(
            int order,
            OpenAiCompatibleProviderProfile profile,
            String name,
            String description,
            String documentationUrl,
            String baseUrl,
            String outputFormat,
            List<LlmProviderField> additionalFields) {
        return new OpenAiCompatibleProviderContribution(
                order,
                LlmProviderFields.provider(
                        profile.providerId(),
                        name,
                        description,
                        documentationUrl,
                        OPENAI_CHAT_COMPLETIONS,
                        LlmProviderFields.cloudFields(
                                baseUrl,
                                outputFormat,
                                profile.defaultTokenLimitParameter(),
                                additionalFields)),
                profile);
    }

    private static OpenAiCompatibleProviderContribution local(
            int order,
            OpenAiCompatibleProviderProfile profile,
            String name,
            String description,
            String documentationUrl,
            String baseUrl) {
        return new OpenAiCompatibleProviderContribution(
                order,
                LlmProviderFields.provider(
                        profile.providerId(),
                        name,
                        description,
                        documentationUrl,
                        OPENAI_CHAT_COMPLETIONS,
                        LlmProviderFields.localCompatibleFields(
                                baseUrl,
                                "PROMPT_ONLY")),
                profile);
    }

    private static Map<String, Object> thinking(String type, String reasoningEffort) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("type", type);
        if (reasoningEffort != null) {
            value.put("reasoning_effort", reasoningEffort);
        }
        return Collections.unmodifiableMap(value);
    }

    private static OpenAiCompatibleProviderProfile profile(
            String providerId,
            String defaultTokenLimitParameter,
            OpenAiCompatibleRequestHeader... headers) {
        return new OpenAiCompatibleProviderProfile(
                providerId,
                defaultTokenLimitParameter,
                List.of(headers));
    }
}
