package kz.kazdream.archmind.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;

class PgVectorCodecTest {

    @Test
    void encodesFiniteVectorAsPgVectorLiteral() {
        assertThat(PgVectorCodec.toCosineLiteral(new float[]{1, -2.5f, 0.25f}))
                .isEqualTo("[1.0,-2.5,0.25]");
    }

    @Test
    void rejectsNullVector() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> PgVectorCodec.toCosineLiteral(null))
                .withMessage("vector must not be null");
    }

    @Test
    void rejectsNonFiniteValues() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> PgVectorCodec.toCosineLiteral(
                        new float[]{1, Float.POSITIVE_INFINITY}))
                .withMessage("vector values must be finite");
    }

    @Test
    void rejectsZeroCosineVector() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> PgVectorCodec.toCosineLiteral(new float[]{0, -0.0f}))
                .withMessage("cosine vectors must not be zero");
    }
}
