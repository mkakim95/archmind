package kz.kazdream.archmind.linking.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class DeterministicUuidTest {

    @Test
    void implementsTheRfc4122VersionFiveVector() {
        UUID namespace = UUID.fromString("6ba7b810-9dad-11d1-80b4-00c04fd430c8");

        UUID result = DeterministicUuid.v5(namespace, "www.widgets.com");

        assertThat(result).isEqualTo(UUID.fromString("21f7f8de-8051-5b89-8680-0195ef798b6a"));
        assertThat(result.version()).isEqualTo(5);
        assertThat(result.variant()).isEqualTo(2);
    }
}
