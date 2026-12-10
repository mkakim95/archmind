package kz.kazdream.archmind.retrieval.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import org.junit.jupiter.api.Test;

class ArchitecturePathScoringTest {

    @Test
    void favorsAShorterPathAtEqualMinimumConfidence() {
        double twoSteps = ArchitecturePathScoring.score(0.9, 2, false);
        double sixSteps = ArchitecturePathScoring.score(0.9, 6, false);

        assertThat(twoSteps).isGreaterThan(sixSteps);
        assertThat(twoSteps).isEqualTo(0.81);
    }

    @Test
    void givesExactSeedsABoundedBonus() {
        assertThat(ArchitecturePathScoring.score(1.0, 1, true)).isEqualTo(1.0);
        assertThat(ArchitecturePathScoring.score(0.8, 2, true)).isCloseTo(0.77, within(1e-12));
    }
}
