package kz.kazdream.archmind.servicecatalog.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import kz.kazdream.archmind.servicecatalog.application.DiscoveryService;
import kz.kazdream.archmind.servicecatalog.infrastructure.persistence.JdbcImportStore;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class DiscoveryProjectIdTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void previewAndReceiptPreserveAdjacentLongIdsAsDecimalStrings() {
        var ids = List.of(9007199254740992L, 9007199254740993L);
        var scan = UUID.randomUUID();
        var preview = new DiscoveryService.Preview(scan, UUID.randomUUID(), "COMPLETE", null, true,
                ids.size(), null, null, ids.stream().map(id -> new DiscoveryService.Item(id, "team/" + id,
                        "https://example.org/team/" + id, "main", false, false, false, "NEW", List.of("NEW"))).toList());
        var receipt = new JdbcImportStore.Receipt(UUID.randomUUID(), scan, ids.stream().map(id ->
                new JdbcImportStore.Item(id, id.toString(), "PENDING", null, null, null, null)).toList());

        for (var response : List.of(preview, receipt)) {
            var items = mapper.readTree(mapper.writeValueAsString(response)).get("items");
            for (int i = 0; i < ids.size(); i++) {
                var project = items.get(i).get("projectId");
                assertThat(project.isString()).isTrue();
                assertThat(project.asString()).isEqualTo(ids.get(i).toString());
            }
        }
    }

    @Test
    void submissionBindsDistinctKeysBackToLongs() {
        var selection = mapper.readValue("""
                {"selectedNames":{"9007199254740992":"source","9007199254740993":"consumer"},"idempotencyKey":"key"}
                """, DiscoveryImportController.Selection.class);
        assertThat(selection.selectedNames()).containsEntry(9007199254740992L, "source")
                .containsEntry(9007199254740993L, "consumer");
    }
}
