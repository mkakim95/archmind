package kz.kazdream.archmind.indexing.domain.technology;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class TechnologyDetectionDomainTest {

    private static final TechnologyCandidate JAVA =
            new TechnologyCandidate(TechnologyCategory.LANGUAGE, "Java", null);

    @Test
    void isImmutableAndJacksonRoundTripsWithoutLosingDetectorProvenance() throws Exception {
        TechnologyDetectionSignal signal = new TechnologyDetectionSignal(
                JAVA, 0.95, 42, 7, "fixture-detector", "1.2.0");
        FileTechnologyDetection detection =
                new FileTechnologyDetection("src/main/java/App.java", List.of(signal));
        ObjectMapper objectMapper = new ObjectMapper();

        FileTechnologyDetection restored = objectMapper.readValue(
                objectMapper.writeValueAsString(detection),
                FileTechnologyDetection.class);

        assertThat(restored).isEqualTo(detection);
        assertThat(restored.signals()).isUnmodifiable();
    }

    @Test
    void rejectsUnsafeOrUnboundedValues() {
        assertThatIllegalArgumentException().isThrownBy(() ->
                new TechnologyCandidate(TechnologyCategory.LANGUAGE, "line\nbreak", null));
        assertThatIllegalArgumentException().isThrownBy(() ->
                new TechnologyCandidate(TechnologyCategory.BUILD_TOOL, "Gradle", "8.14"));
        assertThatIllegalArgumentException().isThrownBy(() ->
                new TechnologyDetectionSignal(
                        JAVA, Double.NaN, 1, null, "fixture", "1"));
        assertThatIllegalArgumentException().isThrownBy(() ->
                new TechnologyDetectionSignal(
                        JAVA, 1, 0, null, "fixture", "1"));
        assertThatIllegalArgumentException().isThrownBy(() ->
                new TechnologyDetectionSignal(
                        JAVA, 1, 1, 0, "fixture", "1"));
        assertThatIllegalArgumentException().isThrownBy(() ->
                FileTechnologyDetection.empty("../outside.java"));
    }
}
