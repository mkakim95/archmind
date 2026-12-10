package kz.kazdream.archmind.chat.infrastructure.web;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import kz.kazdream.archmind.chat.application.ChatProviderException;
import kz.kazdream.archmind.chat.application.ChatRateLimitedException;
import kz.kazdream.archmind.chat.application.ChatRequestException;
import kz.kazdream.archmind.web.ApiError;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = GroundedChatController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ChatApiExceptionHandler {

    @ExceptionHandler(ChatRequestException.class)
    ResponseEntity<ApiError> invalidRequest(
            ChatRequestException exception,
            HttpServletRequest request) {
        HttpStatus status = switch (exception.code()) {
            case "CHAT_SESSION_NOT_FOUND" -> HttpStatus.NOT_FOUND;
            case "CHAT_SESSION_ARCHIVED" -> HttpStatus.CONFLICT;
            default -> HttpStatus.BAD_REQUEST;
        };
        return response(status, exception.code(), exception.getMessage(), request);
    }

    @ExceptionHandler(ChatRateLimitedException.class)
    ResponseEntity<ApiError> rateLimited(
            ChatRateLimitedException exception,
            HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, Long.toString(retryAfterSeconds(exception.retryAfter())))
                .body(body(
                        HttpStatus.TOO_MANY_REQUESTS,
                        exception.code(),
                        exception.getMessage(),
                        request));
    }

    @ExceptionHandler(ChatProviderException.class)
    ResponseEntity<ApiError> providerFailure(
            ChatProviderException exception,
            HttpServletRequest request) {
        return response(
                HttpStatus.SERVICE_UNAVAILABLE,
                "CHAT_PROVIDER_FAILURE",
                "The approved chat-model deployment is unavailable",
                request);
    }

    /** Whole seconds, rounded up, so a sub-second wait is never advertised as an immediate retry. */
    private static long retryAfterSeconds(Duration retryAfter) {
        if (retryAfter == null || retryAfter.isNegative() || retryAfter.isZero()) {
            return 1;
        }
        return retryAfter.plusNanos(999_999_999).toSeconds();
    }

    private static ResponseEntity<ApiError> response(
            HttpStatus status,
            String code,
            String message,
            HttpServletRequest request) {
        return ResponseEntity.status(status).body(body(status, code, message, request));
    }

    private static ApiError body(
            HttpStatus status,
            String code,
            String message,
            HttpServletRequest request) {
        return new ApiError(
                Instant.now(), status.value(), code, message, request.getRequestURI(), Map.of());
    }
}
