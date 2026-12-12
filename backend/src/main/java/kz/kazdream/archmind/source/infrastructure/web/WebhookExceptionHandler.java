package kz.kazdream.archmind.source.infrastructure.web;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import kz.kazdream.archmind.source.application.PushWebhookException;
import kz.kazdream.archmind.source.application.port.out.SourceClientException;
import kz.kazdream.archmind.source.infrastructure.gitea.GiteaWebhookController;
import kz.kazdream.archmind.source.infrastructure.github.GitHubWebhookController;
import kz.kazdream.archmind.source.infrastructure.gitlab.GitLabWebhookController;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = {
    GitLabWebhookController.class,
    GitHubWebhookController.class,
    GiteaWebhookController.class
})
@Order(Ordered.HIGHEST_PRECEDENCE)
public class WebhookExceptionHandler {

    @ExceptionHandler(WebhookAuthenticationException.class)
    ResponseEntity<WebhookError> authentication(
            WebhookAuthenticationException exception,
            HttpServletRequest request) {
        HttpStatus status = exception.configurationError()
                ? HttpStatus.SERVICE_UNAVAILABLE
                : HttpStatus.UNAUTHORIZED;
        return response(status, exception.code(), exception.getMessage(), request);
    }

    @ExceptionHandler(SourceClientException.class)
    ResponseEntity<WebhookError> sourceUnavailable(HttpServletRequest request) {
        return response(HttpStatus.SERVICE_UNAVAILABLE, "SOURCE_BRANCH_UNAVAILABLE",
                "Could not verify the current source branch", request);
    }

    @ExceptionHandler(PushWebhookException.class)
    ResponseEntity<WebhookError> malformed(
            PushWebhookException exception,
            HttpServletRequest request) {
        return response(HttpStatus.BAD_REQUEST, exception.code(), exception.getMessage(), request);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<WebhookError> invalidDeliveryContext(
            IllegalArgumentException exception,
            HttpServletRequest request) {
        return response(
                HttpStatus.BAD_REQUEST,
                "MALFORMED_WEBHOOK_DELIVERY_CONTEXT",
                "Webhook delivery headers are malformed",
                request);
    }

    private static ResponseEntity<WebhookError> response(
            HttpStatus status,
            String code,
            String message,
            HttpServletRequest request) {
        return ResponseEntity.status(status)
                .body(new WebhookError(
                        Instant.now(), status.value(), code, message, request.getRequestURI()));
    }
}
