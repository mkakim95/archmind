package kz.kazdream.archmind.servicecatalog.infrastructure.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import kz.kazdream.archmind.servicecatalog.application.CatalogConflictException;
import kz.kazdream.archmind.servicecatalog.application.CatalogGroupNotFoundException;
import kz.kazdream.archmind.servicecatalog.application.SaveGroupCommand;
import kz.kazdream.archmind.servicecatalog.application.ServiceGroupView;
import kz.kazdream.archmind.servicecatalog.application.port.in.ServiceGroupUseCase;
import kz.kazdream.archmind.web.ApiExceptionHandler;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

class ServiceGroupControllerTest {

    private static final UUID GROUP_ID = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final UUID PARENT_ID = UUID.fromString("20000000-0000-0000-0000-000000000002");
    private static final Instant NOW = Instant.parse("2026-07-22T05:00:00Z");

    private ServiceGroupUseCase groups;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        groups = mock(ServiceGroupUseCase.class);
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        mvc = MockMvcBuilders.standaloneSetup(new ServiceGroupController(groups))
                .setControllerAdvice(new CatalogApiExceptionHandler(), new ApiExceptionHandler())
                .setValidator(validator)
                .build();
    }

    @Test
    void listsGroupsOrderedByPath() throws Exception {
        when(groups.list()).thenReturn(List.of(
                view(PARENT_ID, null, "Platform", "platform", 0, 0),
                view(GROUP_ID, PARENT_ID, "Billing", "platform/billing", 1, 2)));

        mvc.perform(get("/api/service-groups"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].path").value("platform"))
                .andExpect(jsonPath("$[0].parentGroupId").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$[1].path").value("platform/billing"))
                .andExpect(jsonPath("$[1].parentGroupId").value(PARENT_ID.toString()))
                .andExpect(jsonPath("$[1].depth").value(1))
                .andExpect(jsonPath("$[1].serviceCount").value(2));
    }

    @Test
    void createsASubgroupAndReturnsItsLocation() throws Exception {
        when(groups.create(any())).thenReturn(view(GROUP_ID, PARENT_ID, "Billing", "platform/billing", 1, 0));

        mvc.perform(post("/api/service-groups")
                        .contentType("application/json")
                        .content("""
                                {
                                  "name": "Billing",
                                  "parentGroupId": "20000000-0000-0000-0000-000000000002"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/api/service-groups/" + GROUP_ID))
                .andExpect(jsonPath("$.name").value("Billing"));

        ArgumentCaptor<SaveGroupCommand> command = ArgumentCaptor.forClass(SaveGroupCommand.class);
        verify(groups).create(command.capture());
        Assertions.assertThat(command.getValue().parentGroupId()).isEqualTo(PARENT_ID);
    }

    @Test
    void rejectsAGroupWithoutAName() throws Exception {
        mvc.perform(post("/api/service-groups").contentType("application/json").content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.fieldErrors.name").exists());
    }

    @Test
    void renamesAGroupAndReportsDuplicateNames() throws Exception {
        when(groups.update(eq(GROUP_ID), any()))
                .thenReturn(view(GROUP_ID, null, "Invoicing", "invoicing", 0, 0))
                .thenThrow(new CatalogConflictException(
                        "DUPLICATE_GROUP_NAME", "A group with this name already exists next to it"));
        String request = "{\"name\":\"Invoicing\"}";

        mvc.perform(put("/api/service-groups/{id}", GROUP_ID)
                        .contentType("application/json")
                        .content(request))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.path").value("invoicing"));

        mvc.perform(put("/api/service-groups/{id}", GROUP_ID)
                        .contentType("application/json")
                        .content(request))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_GROUP_NAME"));
    }

    @Test
    void deletesAnEmptyGroupAndKeepsAGroupThatStillHoldsServices() throws Exception {
        mvc.perform(delete("/api/service-groups/{id}", GROUP_ID)).andExpect(status().isNoContent());

        doThrow(new CatalogConflictException(
                        "GROUP_NOT_EMPTY", "Move the services out of this group before deleting it"))
                .when(groups)
                .delete(GROUP_ID);

        mvc.perform(delete("/api/service-groups/{id}", GROUP_ID))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("GROUP_NOT_EMPTY"));
    }

    @Test
    void reportsAnUnknownGroup() throws Exception {
        doThrow(new CatalogGroupNotFoundException(GROUP_ID)).when(groups).delete(GROUP_ID);

        mvc.perform(delete("/api/service-groups/{id}", GROUP_ID))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("GROUP_NOT_FOUND"));
    }

    private static ServiceGroupView view(
            UUID id, UUID parentId, String name, String path, int depth, int serviceCount) {
        return new ServiceGroupView(
                id,
                parentId,
                name,
                path.substring(path.lastIndexOf('/') + 1),
                path,
                depth,
                serviceCount,
                NOW,
                NOW);
    }
}
