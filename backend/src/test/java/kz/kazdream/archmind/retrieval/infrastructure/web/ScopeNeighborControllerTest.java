package kz.kazdream.archmind.retrieval.infrastructure.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import kz.kazdream.archmind.retrieval.application.port.in.ScopeNeighborLookup.Neighbor;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class ScopeNeighborControllerTest {
    @Test
    void returnsTheWitnessForAScopeAndRejectsEmptyOrOversizedRequests() throws Exception {
        var source = UUID.randomUUID();
        var peer = UUID.randomUUID();
        var witness = new Neighbor(peer, source, "resource.changed", UUID.randomUUID(), UUID.randomUUID());
        var mvc = MockMvcBuilders.standaloneSetup(new ScopeNeighborController(
                ids -> ids.contains(source) ? List.of(witness) : List.of())).build();
        var url = "/api/chat/scope/neighbors";
        mvc.perform(post(url).contentType("application/json").content("{\"serviceIds\":[\"" + source + "\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].serviceId").value(peer.toString()))
                .andExpect(jsonPath("$[0].resourceName").value("resource.changed"))
                .andExpect(jsonPath("$[0].selectedInteractionId").value(witness.selectedInteractionId().toString()))
                .andExpect(jsonPath("$[0].neighborInteractionId").value(witness.neighborInteractionId().toString()));
        var oversized = IntStream.range(0, 51).mapToObj(i -> "\"" + new UUID(0, i) + "\"")
                .collect(Collectors.joining(","));
        for (String ids : List.of("", oversized)) {
            mvc.perform(post(url).contentType("application/json").content("{\"serviceIds\":[" + ids + "]}"))
                    .andExpect(status().isBadRequest());
        }
    }
}
