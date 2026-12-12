package kz.kazdream.archmind.servicecatalog.infrastructure.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.UUID;
import kz.kazdream.archmind.llm.application.port.out.EmbeddingCoverageStore;
import kz.kazdream.archmind.servicecatalog.application.CatalogConflictException;
import kz.kazdream.archmind.servicecatalog.application.CatalogRepositoryValidationException;
import kz.kazdream.archmind.servicecatalog.application.RegisterServiceCommand;
import kz.kazdream.archmind.servicecatalog.application.ServiceCatalogView;
import kz.kazdream.archmind.servicecatalog.application.ServiceIndexingStatusView;
import kz.kazdream.archmind.servicecatalog.application.UpdateServiceCommand;
import kz.kazdream.archmind.servicecatalog.application.port.in.ServiceCatalogUseCase;
import kz.kazdream.archmind.servicecatalog.application.port.out.SourceRepositoryValidationPort.RepositoryValidationResult;
import kz.kazdream.archmind.servicecatalog.application.port.out.SourceRepositoryValidationPort.ValidationStatus;
import kz.kazdream.archmind.web.ApiExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class ServiceCatalogControllerTest {

    private static final UUID SERVICE_ID = UUID.fromString("10000000-0000-0000-0000-000000000001");

    private ServiceCatalogUseCase catalog;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        catalog = mock(ServiceCatalogUseCase.class);
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        mvc = MockMvcBuilders.standaloneSetup(new ServiceCatalogController(catalog))
                .setControllerAdvice(new CatalogApiExceptionHandler(), new ApiExceptionHandler())
                .setValidator(validator)
                .build();
    }

    @Test
    void registersAServiceAndDefaultsActivationToTrue() throws Exception {
        when(catalog.register(any())).thenReturn(view());

        mvc.perform(post("/api/services")
                        .contentType("application/json")
                        .content("""
                                {
                                  "name": "Orders",
                                  "provider": "GITLAB",
                                  "repositoryUrl": "https://gitlab.example.com/team/orders.git",
                                  "providerProjectId": 101,
                                  "indexedBranch": "main"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/api/services/" + SERVICE_ID))
                .andExpect(jsonPath("$.id").value(SERVICE_ID.toString()))
                .andExpect(jsonPath("$.name").value("Orders"))
                .andExpect(jsonPath("$.repositoryUrl")
                        .value("https://gitlab.example.com/team/orders.git"))
                .andExpect(jsonPath("$.providerProjectId").value(101))
                .andExpect(jsonPath("$.indexedBranch").value("main"))
                .andExpect(jsonPath("$.language").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.framework").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.frameworkVersion").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.buildTool").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.active").value(true))
                .andExpect(jsonPath("$.lastIndexedCommit").doesNotExist())
                .andExpect(jsonPath("$.lastIndexingStatus").value("NOT_INDEXED"));

        ArgumentCaptor<RegisterServiceCommand> command =
                ArgumentCaptor.forClass(RegisterServiceCommand.class);
        verify(catalog).register(command.capture());
        org.assertj.core.api.Assertions.assertThat(command.getValue().active()).isTrue();
    }

    @Test
    void returnsDeterministicValidationErrorsForIncompleteRequests() throws Exception {
        mvc.perform(post("/api/services")
                        .contentType("application/json")
                        .content("{\"name\":\"Orders\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.fieldErrors.repositoryUrl").exists())
                .andExpect(jsonPath("$.fieldErrors.provider").exists())
                .andExpect(jsonPath("$.fieldErrors.indexedBranch").exists());
    }

    @Test
    void mapsDuplicateConfigurations() throws Exception {
        when(catalog.register(any()))
                .thenThrow(new CatalogConflictException(
                        "DUPLICATE_SOURCE_PROJECT", "This GitLab project is already registered"));

        String request = """
                {
                  "name": "Orders",
                  "provider": "GITLAB",
                  "repositoryUrl": "https://gitlab.example.com/team/orders.git",
                  "providerProjectId": 101,
                  "indexedBranch": "main",
                  "active": true
                }
                """;

        mvc.perform(post("/api/services").contentType("application/json").content(request))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_SOURCE_PROJECT"));
    }

    @Test
    void returnsNotFoundForUnknownService() throws Exception {
        when(catalog.get(SERVICE_ID))
                .thenThrow(new kz.kazdream.archmind.servicecatalog.application.CatalogNotFoundException(
                        SERVICE_ID));

        mvc.perform(get("/api/services/{id}", SERVICE_ID))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("SERVICE_NOT_FOUND"));
    }

    @Test
    void mapsPermanentAndRetryableGitLabValidationFailures() throws Exception {
        when(catalog.register(any()))
                .thenThrow(new CatalogRepositoryValidationException(new RepositoryValidationResult(
                        ValidationStatus.BRANCH_NOT_FOUND,
                        "GitLab branch was not found",
                        false)))
                .thenThrow(new CatalogRepositoryValidationException(new RepositoryValidationResult(
                        ValidationStatus.RATE_LIMITED,
                        "GitLab rate limit was reached",
                        true)));
        String request = """
                {
                  "name": "Orders",
                  "provider": "GITLAB",
                  "repositoryUrl": "https://gitlab.example.com/team/orders.git",
                  "providerProjectId": 101,
                  "indexedBranch": "main"
                }
                """;

        mvc.perform(post("/api/services").contentType("application/json").content(request))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("SOURCE_BRANCH_NOT_FOUND"));
        mvc.perform(post("/api/services").contentType("application/json").content(request))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SOURCE_RATE_LIMITED"));
    }

    @Test
    void exposesUpdateActivationAndStatusContracts() throws Exception {
        ServiceCatalogView inactive = new ServiceCatalogView(
                SERVICE_ID,
                "Orders API",
                "GITLAB",
                "https://gitlab.example.com/team/orders.git",
                101,
                "release/2.0",
                null,
                null,
                "Kotlin",
                "Ktor",
                "3.1.2",
                "Gradle",
                false,
                false,
                "a".repeat(40),
                "SUCCEEDED",
                Instant.parse("2026-07-21T10:00:00Z"),
                Instant.parse("2026-07-21T11:00:00Z"));
        when(catalog.update(any(), any())).thenReturn(inactive);
        when(catalog.changeActivation(SERVICE_ID, false)).thenReturn(inactive);
        when(catalog.getIndexingStatus(SERVICE_ID))
                .thenReturn(new ServiceIndexingStatusView(
                        SERVICE_ID,
                        false,
                        false,
                        "Kotlin",
                        "Ktor",
                        "3.1.2",
                        "Gradle",
                        "a".repeat(40),
                        "SUCCEEDED",
                        "COMPLETED",
                        "a".repeat(40),
                        "NOT_BUILT",
                        null,
                        new EmbeddingCoverageStore.Coverage(false, 0, 0, 0, 0),
                        Instant.parse("2026-07-21T11:00:00Z")));

        mvc.perform(put("/api/services/{id}", SERVICE_ID)
                        .contentType("application/json")
                        .content("""
                                {
                                  "name": "Orders API",
                                  "provider": "GITLAB",
                                  "repositoryUrl": "https://gitlab.example.com/team/orders.git",
                                  "providerProjectId": 101,
                                  "indexedBranch": "release/2.0",
                                  "active": false
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.indexedBranch").value("release/2.0"))
                .andExpect(jsonPath("$.active").value(false));

        ArgumentCaptor<UpdateServiceCommand> update =
                ArgumentCaptor.forClass(UpdateServiceCommand.class);
        verify(catalog).update(org.mockito.ArgumentMatchers.eq(SERVICE_ID), update.capture());
        org.assertj.core.api.Assertions.assertThat(update.getValue().indexedBranch())
                .isEqualTo("release/2.0");

        mvc.perform(patch("/api/services/{id}/activation", SERVICE_ID)
                        .contentType("application/json")
                        .content("{\"active\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.automaticIndexingAvailable").value(false));

        mvc.perform(get("/api/services/{id}/status", SERVICE_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.serviceId").value(SERVICE_ID.toString()))
                .andExpect(jsonPath("$.language").value("Kotlin"))
                .andExpect(jsonPath("$.framework").value("Ktor"))
                .andExpect(jsonPath("$.frameworkVersion").value("3.1.2"))
                .andExpect(jsonPath("$.buildTool").value("Gradle"))
                .andExpect(jsonPath("$.lastIndexedCommit").value("a".repeat(40)))
                .andExpect(jsonPath("$.embeddingCoverage.enabled").value(false))
                .andExpect(jsonPath("$.embeddingCoverage.eligible").value(0))
                .andExpect(jsonPath("$.lastIndexingStatus").value("SUCCEEDED"));
    }

    @Test
    void removesAService() throws Exception {
        mvc.perform(delete("/api/services/{id}", SERVICE_ID))
                .andExpect(status().isNoContent());

        verify(catalog).remove(SERVICE_ID);
    }

    private static ServiceCatalogView view() {
        Instant now = Instant.parse("2026-07-21T10:00:00Z");
        return new ServiceCatalogView(
                SERVICE_ID,
                "Orders",
                "GITLAB",
                "https://gitlab.example.com/team/orders.git",
                101,
                "main",
                null,
                null,
                null,
                null,
                null,
                null,
                true,
                true,
                null,
                "NOT_INDEXED",
                now,
                now);
    }
}
