package kz.kazdream.archmind.chat.infrastructure.llm;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import kz.kazdream.archmind.chat.application.ChatProviderException;
import kz.kazdream.archmind.chat.application.GroundedModelRequest;
import kz.kazdream.archmind.chat.application.GroundedModelResponse;
import kz.kazdream.archmind.chat.application.port.out.GroundedChatModelPort;
import kz.kazdream.archmind.settings.application.LlmSettingsException;
import kz.kazdream.archmind.settings.application.ResolvedLlmSettings;
import kz.kazdream.archmind.settings.application.port.in.LlmSettingsUseCase;
import kz.kazdream.archmind.settings.application.port.out.LlmApiProtocol;
import kz.kazdream.archmind.settings.application.port.out.LlmProviderAdapter;
import kz.kazdream.archmind.settings.application.port.out.LlmProviderCallException;
import kz.kazdream.archmind.settings.application.port.out.LlmProviderPrompt;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Resolves the active provider at the beginning of every request. A settings
 * update therefore applies to the next chat turn without rebuilding the Spring
 * application context, while an in-flight turn keeps its immutable snapshot.
 */
@Component
public final class RuntimeGroundedChatModel implements GroundedChatModelPort {

    private final LlmSettingsUseCase settings;
    private final Map<LlmApiProtocol, LlmProviderAdapter> adapters;
    private final GroundedPromptFactory promptFactory;
    private final BeanOutputConverter<GroundedModelResponse> converter =
            new BeanOutputConverter<>(GroundedModelResponse.class);

    public RuntimeGroundedChatModel(
            LlmSettingsUseCase settings,
            ObjectMapper objectMapper,
            List<LlmProviderAdapter> adapters) {
        this.settings = settings;
        this.adapters = index(adapters);
        this.promptFactory = new GroundedPromptFactory(objectMapper);
    }

    @Override
    public GroundedModelResponse answer(GroundedModelRequest request) {
        Optional<ResolvedLlmSettings> active;
        try {
            active = settings.active();
        } catch (LlmSettingsException exception) {
            throw new ChatProviderException(
                    "The configured chat-model credential is unavailable", exception);
        }
        ResolvedLlmSettings resolved = active.orElseThrow(() -> new ChatProviderException(
                "The approved chat-model deployment is not configured"));
        LlmProviderAdapter adapter = adapters.get(resolved.provider().protocol());
        if (adapter == null) {
            throw new ChatProviderException("The selected chat-model adapter is unavailable");
        }

        LlmProviderPrompt prompt = prompt(request, resolved.integer("maxOutputTokens"));
        RuntimeException lastFailure = null;
        for (int attempt = 1; attempt <= resolved.integer("maxAttempts"); attempt++) {
            try {
                String content = adapter.complete(resolved, prompt);
                return parse(content);
            } catch (LlmProviderCallException exception) {
                lastFailure = exception;
                if (!exception.retryable()) {
                    break;
                }
                if (attempt < resolved.integer("maxAttempts")) {
                    pauseBeforeRetry(exception, attempt);
                }
            } catch (ChatProviderException exception) {
                throw exception;
            }
        }
        throw new ChatProviderException(
                "The configured chat-model failed after bounded retries", lastFailure);
    }

    private static void pauseBeforeRetry(
            LlmProviderCallException exception,
            int attempt) {
        long fallbackMillis = Math.min(2_000L, 100L << Math.min(attempt - 1, 4))
                + ThreadLocalRandom.current().nextLong(51);
        long delayMillis = exception.retryAfter().isZero()
                ? fallbackMillis
                : Math.min(5_000L, exception.retryAfter().toMillis());
        try {
            Thread.sleep(delayMillis);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new ChatProviderException(
                    "The chat-model retry wait was interrupted", interrupted);
        }
    }

    private LlmProviderPrompt prompt(GroundedModelRequest request, int maxOutputTokens) {
        return promptFactory.providerPrompt(request, maxOutputTokens);
    }

    private GroundedModelResponse parse(String content) {
        if (content == null || content.isBlank()) {
            throw new ChatProviderException("The chat-model deployment returned an empty response");
        }
        try {
            return converter.convert(jsonContent(content));
        } catch (RuntimeException exception) {
            throw new ChatProviderException(
                    "The chat-model deployment returned invalid structured output", exception);
        }
    }

    private static String jsonContent(String content) {
        String trimmed = content.strip();
        if (trimmed.startsWith("```")) {
            int firstLine = trimmed.indexOf('\n');
            int closing = trimmed.lastIndexOf("```");
            if (firstLine >= 0 && closing > firstLine) {
                trimmed = trimmed.substring(firstLine + 1, closing).strip();
            }
        }
        return trimmed;
    }

    private static Map<LlmApiProtocol, LlmProviderAdapter> index(
            List<LlmProviderAdapter> adapters) {
        Map<LlmApiProtocol, LlmProviderAdapter> indexed = new LinkedHashMap<>();
        for (LlmProviderAdapter adapter : adapters) {
            if (indexed.putIfAbsent(adapter.protocol(), adapter) != null) {
                throw new IllegalStateException(
                        "multiple LLM provider adapters support " + adapter.protocol());
            }
        }
        return Map.copyOf(indexed);
    }
}
