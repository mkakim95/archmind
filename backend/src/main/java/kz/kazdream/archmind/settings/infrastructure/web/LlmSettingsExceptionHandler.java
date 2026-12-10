package kz.kazdream.archmind.settings.infrastructure.web;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import kz.kazdream.archmind.settings.application.LlmSettingsException;
import kz.kazdream.archmind.web.ApiError;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = LlmSettingsController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
public class LlmSettingsExceptionHandler {

    @ExceptionHandler(LlmSettingsException.class)
    ResponseEntity<ApiError> settingsFailure(
            LlmSettingsException exception,
            HttpServletRequest request) {
        HttpStatus status = HttpStatus.valueOf(exception.status());
        return ResponseEntity.status(status).body(new ApiError(
                Instant.now(),
                status.value(),
                exception.code(),
                exception.getMessage(),
                request.getRequestURI(),
                exception.fieldErrors()));
    }
}

