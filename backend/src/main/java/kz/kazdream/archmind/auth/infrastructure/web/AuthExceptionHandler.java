package kz.kazdream.archmind.auth.infrastructure.web;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import kz.kazdream.archmind.auth.application.AuthenticationException;
import kz.kazdream.archmind.web.ApiError;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = AuthController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
public class AuthExceptionHandler {

    @ExceptionHandler(AuthenticationException.class)
    ResponseEntity<ApiError> authenticationFailure(
            AuthenticationException exception,
            HttpServletRequest request) {
        HttpStatus status = HttpStatus.valueOf(exception.status());
        ResponseEntity.BodyBuilder response = ResponseEntity.status(status);
        Duration retryAfter = exception.retryAfter();
        if (retryAfter != null && !retryAfter.isNegative()) {
            response.header(HttpHeaders.RETRY_AFTER, String.valueOf(Math.max(1, retryAfter.toSeconds())));
        }
        return response.body(new ApiError(
                Instant.now(),
                status.value(),
                exception.code(),
                exception.getMessage(),
                request.getRequestURI(),
                Map.of()));
    }
}
