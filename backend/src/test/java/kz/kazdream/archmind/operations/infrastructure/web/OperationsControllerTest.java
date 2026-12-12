package kz.kazdream.archmind.operations.infrastructure.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import kz.kazdream.archmind.operations.application.OperationsQuery;
import kz.kazdream.archmind.web.ApiExceptionHandler;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class OperationsControllerTest {
    @Test
    void validatesPageBoundsAndUsesTheServerClock() throws Exception {
        var clock = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
        OperationsQuery query = (offset, limit, now) -> new OperationsQuery.Page(
                List.of(), offset == 0 && limit == 50, now);
        var mvc = MockMvcBuilders.standaloneSetup(new OperationsController(query, clock))
                .setControllerAdvice(new ApiExceptionHandler()).build();
        String path = "/api/operations/services";
        mvc.perform(get(path)).andExpect(status().isOk())
                .andExpect(jsonPath("$.hasMore").value(true))
                .andExpect(jsonPath("$.asOf").value("2026-01-01T00:00:00Z"));
        mvc.perform(get(path).param("offset", "-1")).andExpect(status().isBadRequest());
        mvc.perform(get(path).param("limit", "0")).andExpect(status().isBadRequest());
        mvc.perform(get(path).param("limit", "101")).andExpect(status().isBadRequest());
        mvc.perform(get(path).param("limit", "100")).andExpect(status().isOk());
    }
}
