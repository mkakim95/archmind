package kz.kazdream.archmind.settings.infrastructure.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import java.util.Set;
import kz.kazdream.archmind.settings.application.LlmSettingsCommand;
import kz.kazdream.archmind.settings.application.port.in.LlmSettingsUseCase;
import kz.kazdream.archmind.settings.domain.LlmSettingsStatus;
import kz.kazdream.archmind.settings.domain.LlmSettingsView;
import kz.kazdream.archmind.settings.infrastructure.security.SettingsWriteAuthorizer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class LlmSettingsControllerTest {

    private LlmSettingsUseCase settings;
    private SettingsWriteAuthorizer authorizer;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        settings = mock(LlmSettingsUseCase.class);
        authorizer = mock(SettingsWriteAuthorizer.class);
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        mvc = MockMvcBuilders.standaloneSetup(new LlmSettingsController(settings, authorizer))
                .setControllerAdvice(new LlmSettingsExceptionHandler())
                .setValidator(validator)
                .build();
    }

    @Test
    void returnsOnlyRedactedCredentialState() throws Exception {
        when(settings.view()).thenReturn(new LlmSettingsView(
                true,
                true,
                "openai",
                Map.of("model", "gpt-test"),
                Set.of("apiKey"),
                LlmSettingsStatus.READY,
                1,
                java.time.Instant.parse("2026-07-27T00:00:00Z"),
                true,
                "TOKEN_REQUIRED",
                java.util.List.of()));

        mvc.perform(get("/api/settings/llm"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.configuredSecretKeys[0]").value("apiKey"))
                .andExpect(jsonPath("$.values.apiKey").doesNotExist())
                .andExpect(jsonPath("$.encryptedSecrets").doesNotExist());
    }

    @Test
    void authorizesAndMapsAProtectedSaveWithoutEchoingTheSecret() throws Exception {
        when(settings.save(any())).thenReturn(new LlmSettingsView(
                true,
                true,
                "openai",
                Map.of("model", "gpt-test"),
                Set.of("apiKey"),
                LlmSettingsStatus.READY,
                1,
                null,
                true,
                "TOKEN_REQUIRED",
                java.util.List.of()));

        mvc.perform(put("/api/settings/llm")
                        .header("X-ArchMind-Settings-Token", "admin-token")
                        .contentType("application/json")
                        .content("""
                                {
                                  "version": 0,
                                  "enabled": true,
                                  "providerId": "openai",
                                  "values": {"model": "gpt-test"},
                                  "secrets": {"apiKey": "unmistakable-secret-991"},
                                  "clearSecretKeys": []
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.configuredSecretKeys[0]").value("apiKey"))
                .andExpect(jsonPath("$.secrets").doesNotExist());

        verify(authorizer).authorize(any(), org.mockito.ArgumentMatchers.eq("admin-token"));
        ArgumentCaptor<LlmSettingsCommand> command =
                ArgumentCaptor.forClass(LlmSettingsCommand.class);
        verify(settings).save(command.capture());
        assertThatSecretWasAccepted(command.getValue());
    }

    @Test
    void rejectsNullCredentialNamesAsValidationErrors() throws Exception {
        mvc.perform(put("/api/settings/llm")
                        .contentType("application/json")
                        .content("""
                                {
                                  "version": 0,
                                  "enabled": false,
                                  "providerId": "ollama",
                                  "values": {},
                                  "secrets": {},
                                  "clearSecretKeys": [null]
                                }
                                """))
                .andExpect(status().isBadRequest());

        org.mockito.Mockito.verifyNoInteractions(authorizer, settings);
    }

    private static void assertThatSecretWasAccepted(LlmSettingsCommand command) {
        org.assertj.core.api.Assertions.assertThat(command.secrets())
                .containsEntry("apiKey", "unmistakable-secret-991");
    }
}
