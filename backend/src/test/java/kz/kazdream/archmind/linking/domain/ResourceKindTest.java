package kz.kazdream.archmind.linking.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class ResourceKindTest {

    @Test
    void acceptsAnUnknownFutureKindWithoutAClosedEnum() {
        assertThat(new ResourceKind("OBJECT_STORAGE_BUCKET").value())
                .isEqualTo("OBJECT_STORAGE_BUCKET");
    }

    @Test
    void rejectsBlankKinds() {
        assertThatThrownBy(() -> new ResourceKind("  "))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
