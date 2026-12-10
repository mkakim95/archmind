package kz.kazdream.archmind.diagram.infrastructure.web;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.Map;
import kz.kazdream.archmind.diagram.application.DiagramRequestException;
import kz.kazdream.archmind.web.ApiError;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = VerifiedDiagramController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
public class DiagramApiExceptionHandler {

    @ExceptionHandler(DiagramRequestException.class)
    ResponseEntity<ApiError> invalidRequest(
            DiagramRequestException exception,
            HttpServletRequest request) {
        return ResponseEntity.badRequest().body(new ApiError(
                Instant.now(),
                HttpStatus.BAD_REQUEST.value(),
                exception.code(),
                exception.getMessage(),
                request.getRequestURI(),
                Map.of()));
    }
}
