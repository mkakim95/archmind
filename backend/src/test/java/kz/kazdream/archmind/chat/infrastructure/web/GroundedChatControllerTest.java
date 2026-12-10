package kz.kazdream.archmind.chat.infrastructure.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import kz.kazdream.archmind.chat.application.ChatCommand;
import kz.kazdream.archmind.chat.application.ChatProviderException;
import kz.kazdream.archmind.chat.application.port.in.GroundedChatUseCase;
import kz.kazdream.archmind.chat.domain.ChatAnswer;
import kz.kazdream.archmind.chat.domain.ChatAnswerStatus;
import kz.kazdream.archmind.chat.domain.ChatEvidence;
import kz.kazdream.archmind.chat.domain.ChatResponseMode;
import kz.kazdream.archmind.chat.infrastructure.security.ChatRateLimitGuard;
import kz.kazdream.archmind.chat.infrastructure.security.ChatRateLimitProperties;
import kz.kazdream.archmind.infrastructure.ratelimit.InMemoryRateLimiter;
import kz.kazdream.archmind.infrastructure.ratelimit.RateLimitPolicy;
import kz.kazdream.archmind.web.ApiExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

class GroundedChatControllerTest {

    private static final UUID SERVICE_ID = UUID.randomUUID();

    /** Fixed so the advertised retry window is exact rather than clock-dependent. */
    private static final Clock CLOCK =
            Clock.fixed(Instant.parse("2026-01-01T10:00:00Z"), ZoneOffset.UTC);

    private GroundedChatUseCase chat;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        chat = mock(GroundedChatUseCase.class);
        mvc = mockMvc(new RateLimitPolicy(20, Duration.ofMinutes(1)));
    }

    private MockMvc mockMvc(RateLimitPolicy perClient) {
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        ChatRateLimitGuard rateLimit = new ChatRateLimitGuard(
                new InMemoryRateLimiter(CLOCK),
                new ChatRateLimitProperties(
                        true, perClient, new RateLimitPolicy(1_000, Duration.ofMinutes(1))));
        return MockMvcBuilders.standaloneSetup(new GroundedChatController(chat, rateLimit))
                .setControllerAdvice(new ChatApiExceptionHandler(), new ApiExceptionHandler())
                .setValidator(validator)
                .build();
    }

    @Test
    void listsPastSessionsWithoutSubmittingAQuestion() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/chat/sessions"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray());
    }

    @Test
    void acceptsSelectedServicesAndReturnsStructuredEvidence() throws Exception {
        UUID sessionId = UUID.randomUUID();
        UUID messageId = UUID.randomUUID();
        UUID evidenceId = UUID.randomUUID();
        when(chat.ask(any())).thenReturn(new ChatAnswer(
                sessionId,
                messageId,
                ChatResponseMode.DIRECT,
                ChatAnswerStatus.ANSWERED,
                "orders consumes resource.changed.",
                List.of(new ChatEvidence(
                        evidenceId,
                        UUID.randomUUID(),
                        "orders",
                        "src/Consumer.java",
                        10,
                        12,
                        "a".repeat(40),
                        "java-events",
                        0.95,
                        "https://gitlab.example.com/team/orders/-/blob/"
                                + "a".repeat(40) + "/src/Consumer.java#L10-12"))));

        mvc.perform(post("/api/chat/messages")
                        .contentType("application/json")
                        .content("""
                                {
                                  "question": "Who consumes resource.changed?",
                                  "serviceIds": ["%s"],
                                  "responseLocale": "ru"
                                }
                                """.formatted(SERVICE_ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mode").value("DIRECT"))
                .andExpect(jsonPath("$.status").value("ANSWERED"))
                .andExpect(jsonPath("$.evidence[0].id").value(evidenceId.toString()))
                .andExpect(jsonPath("$.evidence[0].analyzer").value("java-events"))
                .andExpect(jsonPath("$.evidence[0].url").value(
                        "https://gitlab.example.com/team/orders/-/blob/"
                                + "a".repeat(40) + "/src/Consumer.java#L10-12"));

        ArgumentCaptor<ChatCommand> command = ArgumentCaptor.forClass(ChatCommand.class);
        verify(chat).ask(command.capture());
        org.assertj.core.api.Assertions.assertThat(command.getValue().serviceIds())
                .containsExactly(SERVICE_ID);
        org.assertj.core.api.Assertions.assertThat(command.getValue().responseLocale())
                .isEqualTo("ru");
    }

    @Test
    void rejectsBlankQuestionsAndMissingSelections() throws Exception {
        mvc.perform(post("/api/chat")
                        .contentType("application/json")
                        .content("{\"question\":\" \",\"serviceIds\":[]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.fieldErrors.question").exists())
                .andExpect(jsonPath("$.fieldErrors.serviceIds").exists());
    }

    @Test
    void rejectsAnInvalidResponseLocaleBeforeItCanReachTheModelPrompt() throws Exception {
        mvc.perform(post("/api/chat")
                        .contentType("application/json")
                        .content("""
                                {
                                  "question": "Explain it",
                                  "serviceIds": ["%s"],
                                  "responseLocale": "ru_unsafe"
                                }
                                """.formatted(SERVICE_ID)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.fieldErrors.responseLocale").exists());
    }

    @Test
    void distinguishesProviderFailureFromInsufficientData() throws Exception {
        when(chat.ask(any())).thenThrow(new ChatProviderException("timeout"));

        mvc.perform(post("/api/chat")
                        .contentType("application/json")
                        .content("""
                                {"question":"Explain it","serviceIds":["%s"]}
                                """.formatted(SERVICE_ID)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("CHAT_PROVIDER_FAILURE"))
                .andExpect(jsonPath("$.message")
                        .value("The approved chat-model deployment is unavailable"));
    }

    @Test
    void refusesAnOverTheLimitTurnBeforeItCanReachTheModel() throws Exception {
        MockMvc limited = mockMvc(new RateLimitPolicy(1, Duration.ofMinutes(1)));
        String body = """
                {"question":"Explain it","serviceIds":["%s"]}
                """.formatted(SERVICE_ID);

        limited.perform(post("/api/chat/messages").contentType("application/json").content(body))
                .andExpect(status().isOk());

        limited.perform(post("/api/chat/messages").contentType("application/json").content(body))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "60"))
                .andExpect(jsonPath("$.code").value("CHAT_RATE_LIMITED"));

        // The refused turn must not cost a retrieval, an embedding, or a model call.
        verify(chat, times(1)).ask(any());
    }
}
