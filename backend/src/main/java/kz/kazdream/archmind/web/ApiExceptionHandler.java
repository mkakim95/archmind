package kz.kazdream.archmind.web;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.Map;
import java.util.TreeMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.TypeMismatchException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Renders every request failure no module handled itself as an {@link ApiError}.
 *
 * <p>Two families land here. The first is the failures the framework raises before a
 * controller runs — an unreadable body, a rejected {@code @Valid} argument, an unroutable
 * path variable, a method the endpoint does not expose. They belong to no module, so
 * keeping them in one module's advice made that module's presence a precondition for
 * every other module's validation behavior. The second is anything that escapes a
 * controller uncaught: without a fallback the response carries the framework's own body,
 * which has no {@code code}, and a client that reads {@code code} sees the failure as
 * untyped.
 *
 * <p>Ordered last on purpose. It answers for exception types no module claimed, so a
 * module advice — each of which declares the opposite precedence — must always be offered
 * the exception first.
 */
@RestControllerAdvice
@Order(Ordered.LOWEST_PRECEDENCE)
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException exception,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request) {
        Map<String, String> fieldErrors = new TreeMap<>();
        for (FieldError fieldError : exception.getBindingResult().getFieldErrors()) {
            fieldErrors.putIfAbsent(fieldError.getField(), fieldError.getDefaultMessage());
        }
        ApiError error = new ApiError(
                Instant.now(),
                status.value(),
                "VALIDATION_ERROR",
                "Request validation failed",
                path(request),
                fieldErrors);
        return handleExceptionInternal(exception, error, headers, status, request);
    }

    /**
     * Substitutes {@link ApiError} for the framework's {@code ProblemDetail} body while
     * leaving the resolved status and headers alone, so a 405 still advertises {@code Allow}.
     */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception exception,
            Object body,
            HttpHeaders headers,
            HttpStatusCode statusCode,
            WebRequest request) {
        Object rendered = body instanceof ApiError
                ? body
                : new ApiError(
                        Instant.now(),
                        statusCode.value(),
                        code(exception, statusCode),
                        message(exception, statusCode),
                        path(request),
                        Map.of());
        return super.handleExceptionInternal(exception, rendered, headers, statusCode, request);
    }

    /**
     * The last resort for an exception no advice declared.
     *
     * <p>The cause is logged rather than returned: an uncaught failure carries whatever the
     * failing layer put in its message, which for a persistence or provider error is
     * infrastructure detail the caller must not receive.
     */
    @ExceptionHandler(Exception.class)
    ResponseEntity<ApiError> unhandled(Exception exception, HttpServletRequest request) {
        log.error("Unhandled failure serving {} {}", request.getMethod(), request.getRequestURI(), exception);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(new ApiError(
                        Instant.now(),
                        HttpStatus.INTERNAL_SERVER_ERROR.value(),
                        "INTERNAL_ERROR",
                        "The request could not be completed",
                        request.getRequestURI(),
                        Map.of()));
    }

    /** A malformed body and an unconvertible path or query value read the same to a caller. */
    private static String code(Exception exception, HttpStatusCode statusCode) {
        if (exception instanceof HttpMessageNotReadableException
                || exception instanceof TypeMismatchException) {
            return "MALFORMED_REQUEST";
        }
        HttpStatus status = HttpStatus.resolve(statusCode.value());
        return status == null ? "HTTP_" + statusCode.value() : status.name();
    }

    private static String message(Exception exception, HttpStatusCode statusCode) {
        if (exception instanceof HttpMessageNotReadableException
                || exception instanceof TypeMismatchException) {
            return "The request could not be parsed";
        }
        if (exception instanceof ErrorResponse errorResponse) {
            ProblemDetail detail = errorResponse.getBody();
            if (detail.getDetail() != null && !detail.getDetail().isBlank()) {
                return detail.getDetail();
            }
        }
        HttpStatus status = HttpStatus.resolve(statusCode.value());
        return status == null ? "Request failed" : status.getReasonPhrase();
    }

    private static String path(WebRequest request) {
        return request instanceof ServletWebRequest servletRequest
                ? servletRequest.getRequest().getRequestURI()
                : request.getContextPath();
    }
}
