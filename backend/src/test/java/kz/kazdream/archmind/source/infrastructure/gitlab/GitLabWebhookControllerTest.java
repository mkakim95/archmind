package kz.kazdream.archmind.source.infrastructure.gitlab;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URI;
import java.time.Duration;
import kz.kazdream.archmind.source.application.PushWebhookResult;
import kz.kazdream.archmind.source.application.port.in.PushWebhookUseCase;
import kz.kazdream.archmind.source.domain.SourceDeliveryContext;
import kz.kazdream.archmind.source.domain.SourceProvider;
import kz.kazdream.archmind.source.infrastructure.web.WebhookExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

@ExtendWith(OutputCaptureExtension.class)
class GitLabWebhookControllerTest {

    private static final String WEBHOOK_SECRET = "webhook-secret-value";

    private PushWebhookUseCase webhook;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        webhook = mock(PushWebhookUseCase.class);
        var properties = properties(WEBHOOK_SECRET);
        mvc = MockMvcBuilders.standaloneSetup(
                        new GitLabWebhookController(new GitLabWebhookSecretVerifier(properties), webhook))
                .setControllerAdvice(new WebhookExceptionHandler())
                .build();
    }

    @Test
    void rejectsMissingTokenBeforeParsingOrScheduling(CapturedOutput output) throws Exception {
        mvc.perform(post("/api/gitlab/webhooks/push")
                        .header("X-Gitlab-Event", "Push Hook")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("not-json"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_GITLAB_WEBHOOK_TOKEN"))
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString(WEBHOOK_SECRET))));

        verifyNoInteractions(webhook);
        assertThat(output.getAll()).doesNotContain(WEBHOOK_SECRET);
    }

    @Test
    void rejectsInvalidTokenWithoutEchoingIt(CapturedOutput output) throws Exception {
        String suppliedSecret = "attacker-supplied-secret";
        mvc.perform(post("/api/gitlab/webhooks/push")
                        .header("X-Gitlab-Token", suppliedSecret)
                        .header("X-Gitlab-Event", "Push Hook")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("GitLab webhook authentication failed"))
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString(suppliedSecret))));

        verifyNoInteractions(webhook);
        assertThat(output.getAll()).doesNotContain(WEBHOOK_SECRET, suppliedSecret);
    }

    @Test
    void authenticatesBeforePassingRawPayloadAndDeliveryContext() throws Exception {
        when(webhook.receive(eq(SourceProvider.GITLAB), eq("Push Hook"), any(), eq("not-json")))
                .thenReturn(PushWebhookResult.accepted("gitlab:101:main:" + "a".repeat(40)));

        mvc.perform(post("/api/gitlab/webhooks/push")
                        .header("X-Gitlab-Token", WEBHOOK_SECRET)
                        .header("X-Gitlab-Event", "Push Hook")
                        .header("X-Gitlab-Webhook-UUID", "delivery-1")
                        .header("X-Gitlab-Event-UUID", "event-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("not-json"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.stableIdentity")
                        .value("gitlab:101:main:" + "a".repeat(40)));

        ArgumentCaptor<SourceDeliveryContext> context =
                ArgumentCaptor.forClass(SourceDeliveryContext.class);
        verify(webhook).receive(
                eq(SourceProvider.GITLAB), eq("Push Hook"), context.capture(), eq("not-json"));
        assertThat(context.getValue().webhookId()).isEqualTo("delivery-1");
        assertThat(context.getValue().eventId()).isEqualTo("event-1");
    }

    @Test
    void rejectsIngressWhenWebhookSecretIsNotConfigured() throws Exception {
        MockMvc unconfigured = MockMvcBuilders.standaloneSetup(new GitLabWebhookController(
                        new GitLabWebhookSecretVerifier(properties("")), webhook))
                .setControllerAdvice(new WebhookExceptionHandler())
                .build();

        unconfigured.perform(post("/api/gitlab/webhooks/push")
                        .header("X-Gitlab-Token", "anything")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("GITLAB_WEBHOOK_NOT_CONFIGURED"));

        verifyNoInteractions(webhook);
    }

    private static GitLabProperties properties(String secret) {
        return new GitLabProperties(
                URI.create("https://gitlab.example.com/api/v4"),
                "api-token",
                secret,
                Duration.ofSeconds(1),
                Duration.ofSeconds(2));
    }
}
