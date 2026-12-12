package kz.kazdream.archmind.servicecatalog.infrastructure.web;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.Map;
import kz.kazdream.archmind.servicecatalog.application.CatalogConflictException;
import kz.kazdream.archmind.servicecatalog.application.CatalogGroupNotFoundException;
import kz.kazdream.archmind.servicecatalog.application.CatalogNotFoundException;
import kz.kazdream.archmind.servicecatalog.application.CatalogRepositoryValidationException;
import kz.kazdream.archmind.servicecatalog.domain.CatalogValidationException;
import kz.kazdream.archmind.web.ApiError;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = {ServiceCatalogController.class, ServiceGroupController.class, DiscoveryImportController.class})
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CatalogApiExceptionHandler {

    @ExceptionHandler(CatalogNotFoundException.class)
    ResponseEntity<ApiError> notFound(CatalogNotFoundException exception, HttpServletRequest request) {
        return response(
                HttpStatus.NOT_FOUND,
                "SERVICE_NOT_FOUND",
                exception.getMessage(),
                request);
    }

    @ExceptionHandler(CatalogGroupNotFoundException.class)
    ResponseEntity<ApiError> groupNotFound(
            CatalogGroupNotFoundException exception, HttpServletRequest request) {
        return response(
                HttpStatus.NOT_FOUND,
                "GROUP_NOT_FOUND",
                exception.getMessage(),
                request);
    }

    @ExceptionHandler(CatalogConflictException.class)
    ResponseEntity<ApiError> conflict(CatalogConflictException exception, HttpServletRequest request) {
        return response(
                HttpStatus.CONFLICT,
                exception.code(),
                exception.getMessage(),
                request);
    }

    @ExceptionHandler(CatalogValidationException.class)
    ResponseEntity<ApiError> invalidConfiguration(
            CatalogValidationException exception, HttpServletRequest request) {
        return response(
                HttpStatus.BAD_REQUEST,
                exception.code(),
                exception.getMessage(),
                request);
    }

    @ExceptionHandler(CatalogRepositoryValidationException.class)
    ResponseEntity<ApiError> invalidGitLabRepository(
            CatalogRepositoryValidationException exception, HttpServletRequest request) {
        HttpStatus status = exception.retryable()
                ? HttpStatus.SERVICE_UNAVAILABLE
                : HttpStatus.UNPROCESSABLE_ENTITY;
        return response(
                status,
                exception.code(),
                exception.getMessage(),
                request);
    }

    private static ResponseEntity<ApiError> response(
            HttpStatus status,
            String code,
            String message,
            HttpServletRequest request) {
        return ResponseEntity.status(status)
                .body(new ApiError(
                        Instant.now(), status.value(), code, message, request.getRequestURI(), Map.of()));
    }
}
