package kz.kazdream.archmind.capability.http;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class HttpTargetNormalizationTest {

    @Test
    void normalizesServiceDiscoveryIdentityWithoutKnowingARepositoryName() {
        assertThat(HttpTargetNormalization.identity("Inventory-Service.Namespace:8080"))
                .isEqualTo("inventory-service");
        assertThat(HttpTargetNormalization.compactIdentity("inventory_service"))
                .isEqualTo("inventoryservice");
    }

    @Test
    void matchesDeclaredPlaceholderSegmentsOnly() {
        assertThat(HttpTargetNormalization.pathsMatch("/api/resources/{id}", "/api/resources/42?full=true"))
                .isTrue();
        assertThat(HttpTargetNormalization.pathsMatch("/api/resources/{id}", "/api/resources"))
                .isFalse();
        assertThat(HttpTargetNormalization.pathsMatch("/api/other/{id}", "/api/resources/42"))
                .isFalse();
    }
}
