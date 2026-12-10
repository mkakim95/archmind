package kz.kazdream.archmind.chat.infrastructure.llm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import kz.kazdream.archmind.chat.application.ChatProviderException;
import kz.kazdream.archmind.chat.application.GroundedModelRequest;
import kz.kazdream.archmind.settings.application.ResolvedLlmSettings;
import kz.kazdream.archmind.settings.application.port.in.LlmSettingsUseCase;
import kz.kazdream.archmind.settings.application.port.out.LlmApiProtocol;
import kz.kazdream.archmind.settings.application.port.out.LlmProviderAdapter;
import kz.kazdream.archmind.settings.application.port.out.LlmProviderCallException;
import kz.kazdream.archmind.settings.application.port.out.LlmProviderDefinition;
import kz.kazdream.archmind.settings.application.port.out.LlmProviderPrompt;
import kz.kazdream.archmind.settings.domain.LlmProviderCapability;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class RuntimeGroundedChatModelTest {

    @Test
    void retriesOnlyTransientProviderFailures() {
        AtomicInteger calls = new AtomicInteger();
        LlmProviderAdapter adapter = adapter(calls, true);
        RuntimeGroundedChatModel model = model(adapter, 2);

        assertThat(model.answer(new GroundedModelRequest("question", List.of())).claims())
                .isEmpty();
        assertThat(calls).hasValue(2);
    }

    @Test
    void doesNotRetryInvalidStructuredOutput() {
        AtomicInteger calls = new AtomicInteger();
        LlmProviderAdapter adapter = adapter(calls, false);
        RuntimeGroundedChatModel model = model(adapter, 3);

        assertThatThrownBy(() -> model.answer(new GroundedModelRequest("question", List.of())))
                .isInstanceOf(ChatProviderException.class)
                .hasMessageContaining("invalid structured output");
        assertThat(calls).hasValue(1);
    }

    @Test
    void refusesWithoutAnActiveProviderConfigurationInsteadOfCallingAnyModel() {
        AtomicInteger calls = new AtomicInteger();
        LlmSettingsUseCase settings = mock(LlmSettingsUseCase.class);
        when(settings.active()).thenReturn(Optional.empty());
        RuntimeGroundedChatModel model = new RuntimeGroundedChatModel(
                settings,
                new ObjectMapper(),
                List.of(adapter(calls, false)));

        assertThatThrownBy(() -> model.answer(new GroundedModelRequest("question", List.of())))
                .isInstanceOf(ChatProviderException.class)
                .hasMessageContaining("not configured");
        assertThat(calls).hasValue(0);
    }

    @Test
    void strictSchemaAllowsEvidenceBackedClaimsWithoutAFabricatedRelation() {
        AtomicReference<String> schema = new AtomicReference<>();
        LlmProviderAdapter adapter = new LlmProviderAdapter() {
            @Override
            public LlmApiProtocol protocol() {
                return LlmApiProtocol.OPENAI_CHAT_COMPLETIONS;
            }

            @Override
            public String complete(ResolvedLlmSettings settings, LlmProviderPrompt prompt) {
                schema.set(prompt.jsonSchema());
                return """
                        {
                          "claims": [{
                            "text": "Evidence-backed fact",
                            "evidenceIds": ["evidence-1"],
                            "relation": null
                          }]
                        }
                        """;
            }

            @Override
            public List<String> discoverModels(ResolvedLlmSettings settings) {
                return List.of();
            }
        };

        var response = model(adapter, 1)
                .answer(new GroundedModelRequest("question", List.of()));

        assertThat(response.claims()).singleElement().satisfies(claim -> {
            assertThat(claim.text()).isEqualTo("Evidence-backed fact");
            assertThat(claim.relation()).isNull();
        });
        assertThat(schema.get())
                .contains("\"anyOf\"", "{\"type\": \"null\"}")
                .doesNotContain("\"relation\": {\"type\": \"object\"}");
    }

    @Test
    void instructsTheProviderToAnswerInTheQuestionsLanguage() {
        AtomicReference<LlmProviderPrompt> captured = new AtomicReference<>();
        LlmProviderAdapter adapter = new LlmProviderAdapter() {
            @Override
            public LlmApiProtocol protocol() {
                return LlmApiProtocol.OPENAI_CHAT_COMPLETIONS;
            }

            @Override
            public String complete(ResolvedLlmSettings settings, LlmProviderPrompt prompt) {
                captured.set(prompt);
                return "{\"claims\":[]}";
            }

            @Override
            public List<String> discoverModels(ResolvedLlmSettings settings) {
                return List.of();
            }
        };

        model(adapter, 1)
                .answer(new GroundedModelRequest("что делает сервис?", "ru", List.of()));

        assertThat(captured.get().systemMessage())
                .contains(
                        "same natural language as the question field",
                        "identifiers exactly as written in CONTEXT");
        assertThat(captured.get().userMessage())
                .contains(
                        "\"question\":\"что делает сервис?\"",
                        "\"responseLocale\":\"ru\"",
                        "OUTPUT_LANGUAGE_REQUIREMENT",
                        "language identified by BCP 47",
                        "locale \"ru\"");
    }

    private static RuntimeGroundedChatModel model(
            LlmProviderAdapter adapter,
            int maxAttempts) {
        LlmSettingsUseCase settings = mock(LlmSettingsUseCase.class);
        LlmProviderDefinition provider = new LlmProviderDefinition(
                "fixture",
                LlmApiProtocol.OPENAI_CHAT_COMPLETIONS,
                new LlmProviderCapability(
                        "fixture", "Fixture", "Fixture", null, List.of()));
        when(settings.active()).thenReturn(Optional.of(new ResolvedLlmSettings(
                provider,
                Map.of(
                        "maxOutputTokens", 512,
                        "maxAttempts", maxAttempts,
                        "timeoutSeconds", 2),
                Map.of())));
        return new RuntimeGroundedChatModel(settings, new ObjectMapper(), List.of(adapter));
    }

    private static LlmProviderAdapter adapter(AtomicInteger calls, boolean transientFirst) {
        return new LlmProviderAdapter() {
            @Override
            public LlmApiProtocol protocol() {
                return LlmApiProtocol.OPENAI_CHAT_COMPLETIONS;
            }

            @Override
            public String complete(ResolvedLlmSettings settings, LlmProviderPrompt prompt) {
                int call = calls.incrementAndGet();
                if (transientFirst && call == 1) {
                    throw new LlmProviderCallException("temporary", true);
                }
                return transientFirst ? "{\"claims\":[]}" : "not-json";
            }

            @Override
            public List<String> discoverModels(ResolvedLlmSettings settings) {
                return List.of();
            }
        };
    }
}
