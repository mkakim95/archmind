package kz.kazdream.archmind.web;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

/**
 * The shared handler answers for requests that never reached a module's own advice, so the
 * controller and module advice used here are stand-ins: the point is that a module which
 * declares no framework-level handler still returns {@link ApiError}.
 */
class ApiExceptionHandlerTest {

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        // Registered ahead of the module advice on purpose: precedence must come from @Order,
        // not from the order the advice happens to be discovered in.
        mvc = MockMvcBuilders.standaloneSetup(new SampleController())
                .setControllerAdvice(new ApiExceptionHandler(), new SampleModuleExceptionHandler())
                .setValidator(validator)
                .build();
    }

    @Test
    void rejectedRequestBodyIsReportedWithItsFieldErrors() throws Exception {
        mvc.perform(post("/sample")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\" \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.path").value("/sample"))
                .andExpect(jsonPath("$.fieldErrors.name").exists());
    }

    @Test
    void unreadableRequestBodyIsReportedAsMalformed() throws Exception {
        mvc.perform(post("/sample")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
    }

    @Test
    void unhandledFailureIsReportedWithoutRepeatingItsCause() throws Exception {
        mvc.perform(get("/sample/failing"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(jsonPath("$.path").value("/sample/failing"))
                .andExpect(content().string(not(containsString("jdbc:postgresql"))));
    }

    /** The catch-all must not swallow the framework's own failures into a 500. */
    @Test
    void unsupportedMethodKeepsItsStatusAndAllowHeader() throws Exception {
        mvc.perform(delete("/sample"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().exists("Allow"))
                .andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"));
    }

    /** Controllers that signal a status directly must still reach the client with a code. */
    @Test
    void responseStatusExceptionKeepsItsStatusAndReason() throws Exception {
        mvc.perform(get("/sample/absent"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("sample not found"));
    }

    @Test
    void moduleAdviceStillAnswersForItsOwnExceptions() throws Exception {
        mvc.perform(get("/sample/module-failure"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SAMPLE_MODULE_CONFLICT"));
    }

    @RestController
    @RequestMapping("/sample")
    static class SampleController {

        @PostMapping
        String accept(@Valid @RequestBody SampleRequest request) {
            return request.name();
        }

        @GetMapping("/failing")
        String failing() {
            throw new IllegalStateException("connection to jdbc:postgresql://db/archmind refused");
        }

        @GetMapping("/absent")
        String absent() {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "sample not found");
        }

        @GetMapping("/module-failure")
        String moduleFailure() {
            throw new SampleModuleException();
        }
    }

    record SampleRequest(@NotBlank String name) {}

    static class SampleModuleException extends RuntimeException {

        SampleModuleException() {
            super("the sample module rejected this request");
        }
    }

    @RestControllerAdvice(assignableTypes = SampleController.class)
    @Order(Ordered.HIGHEST_PRECEDENCE)
    static class SampleModuleExceptionHandler {

        @ExceptionHandler(SampleModuleException.class)
        ResponseEntity<ApiError> conflict(SampleModuleException exception, HttpServletRequest request) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(new ApiError(
                            Instant.now(),
                            HttpStatus.CONFLICT.value(),
                            "SAMPLE_MODULE_CONFLICT",
                            exception.getMessage(),
                            request.getRequestURI(),
                            Map.of()));
        }
    }
}
