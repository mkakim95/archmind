package kz.kazdream.archmind.servicecatalog.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import kz.kazdream.archmind.source.application.port.out.RepositoryDiscoveryClient.Entry;
import org.junit.jupiter.api.Test;

class DiscoveryDecisionTest {
    @Test
    void aNewProjectIsOnlyAnInventorySuggestion() {
        var entry = new Entry(41L, "platform/source-service",
                "https://gitea.example.com/platform/source-service.git", "main", false, false, false);
        assertThat(DiscoveryDecision.classify(entry, Optional.empty())).isEqualTo(DiscoveryDecision.NEW);
    }
}
