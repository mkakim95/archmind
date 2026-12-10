package kz.kazdream.archmind.source.infrastructure.gitea;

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
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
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
class GiteaWebhookControllerTest {

    private static final String WEBHOOK_SECRET = "gitea-webhook-secret";
    private static final String PAYLOAD = "{\"ref\":\"refs/heads/main\"}";

    private PushWebhookUseCase webhook;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        webhook = mock(PushWebhookUseCase.class);
        mvc = MockMvcBuilders.standaloneSetup(new GiteaWebhookController(
                        new GiteaWebhookSignatureVerifier(properties(WEBHOOK_SECRET)), webhook))
                .setControllerAdvice(new WebhookExceptionHandler())
                .build();
    }

    @Test
    void acceptsDeliveriesSignedWithXGiteaSignature() throws Exception {
        when(webhook.receive(eq(SourceProvider.GITEA), eq("push"), any(), eq(PAYLOAD)))
                .thenReturn(PushWebhookResult.accepted("gitea:42:main:" + "a".repeat(40)));

        mvc.perform(post("/api/gitea/webhooks/push")
                        .header("X-Gitea-Signature", hexSignature(PAYLOAD))
                        .header("X-Gitea-Event", "push")
                        .header("X-Gitea-Hook-ID", "hook-9")
                        .header("X-Gitea-Delivery", "delivery-9")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PAYLOAD))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.stableIdentity").value("gitea:42:main:" + "a".repeat(40)));

        ArgumentCaptor<SourceDeliveryContext> context =
                ArgumentCaptor.forClass(SourceDeliveryContext.class);
        verify(webhook).receive(
                eq(SourceProvider.GITEA), eq("push"), context.capture(), eq(PAYLOAD));
        assertThat(context.getValue().webhookId()).isEqualTo("hook-9");
        assertThat(context.getValue().eventId()).isEqualTo("delivery-9");
    }

    @Test
    void acceptsDeliveriesSignedWithHubSignatureFallback() throws Exception {
        when(webhook.receive(eq(SourceProvider.GITEA), eq("push"), any(), eq(PAYLOAD)))
                .thenReturn(PushWebhookResult.accepted("gitea:42:main:" + "a".repeat(40)));

        mvc.perform(post("/api/gitea/webhooks/push")
                        .header("X-Hub-Signature-256", "sha256=" + hexSignature(PAYLOAD))
                        .header("X-Gitea-Event", "push")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PAYLOAD))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("ACCEPTED"));
    }

    @Test
    void rejectsDeliveriesWhoseSignatureDoesNotCoverTheBody(CapturedOutput output) throws Exception {
        mvc.perform(post("/api/gitea/webhooks/push")
                        .header("X-Gitea-Signature", hexSignature("{\"ref\":\"refs/heads/other\"}"))
                        .header("X-Gitea-Event", "push")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PAYLOAD))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_GITEA_WEBHOOK_SIGNATURE"))
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString(WEBHOOK_SECRET))));

        verifyNoInteractions(webhook);
        assertThat(output.getAll()).doesNotContain(WEBHOOK_SECRET);
    }

    @Test
    void rejectsUnsignedDeliveriesBeforeParsing() throws Exception {
        mvc.perform(post("/api/gitea/webhooks/push")
                        .header("X-Gitea-Event", "push")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PAYLOAD))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_GITEA_WEBHOOK_SIGNATURE"));

        verifyNoInteractions(webhook);
    }

    @Test
    void rejectsIngressWhenTheWebhookSecretIsNotConfigured() throws Exception {
        MockMvc unconfigured = MockMvcBuilders.standaloneSetup(new GiteaWebhookController(
                        new GiteaWebhookSignatureVerifier(properties("")), webhook))
                .setControllerAdvice(new WebhookExceptionHandler())
                .build();

        unconfigured.perform(post("/api/gitea/webhooks/push")
                        .header("X-Gitea-Signature", "00")
                        .header("X-Gitea-Event", "push")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PAYLOAD))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("GITEA_WEBHOOK_NOT_CONFIGURED"));

        verifyNoInteractions(webhook);
    }

    private static String hexSignature(String payload) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(WEBHOOK_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
    }

    private static GiteaProperties properties(String secret) {
        return new GiteaProperties(
                URI.create("https://gitea.example.com/api/v1"),
                "api-token",
                secret,
                Duration.ofSeconds(1),
                Duration.ofSeconds(2));
    }
}
