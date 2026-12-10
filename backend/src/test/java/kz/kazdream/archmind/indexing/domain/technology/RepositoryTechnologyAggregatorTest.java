package kz.kazdream.archmind.indexing.domain.technology;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RepositoryTechnologyAggregatorTest {

    @Test
    void emitsAtMostFourPropertiesInTheStableProductOrder() {
        var properties = RepositoryTechnologyAggregator.aggregate(List.of(
                observation(TechnologyCategory.LANGUAGE, "Java", null, 2_000, "src/App.java"),
                observation(TechnologyCategory.LANGUAGE, "Java", null, 1_000, "src/Api.java"),
                observation(
                        TechnologyCategory.FRAMEWORK,
                        "Spring Boot",
                        "3.5.1",
                        100,
                        "pom.xml"),
                observation(
                        TechnologyCategory.BUILD_TOOL,
                        "Maven",
                        null,
                        100,
                        "pom.xml")));

        assertThat(properties)
                .extracting(
                        RepositoryTechnologyAggregator.DetectedProperty::key,
                        RepositoryTechnologyAggregator.DetectedProperty::value)
                .containsExactly(
                        tuple(RepositoryTechnologyAggregator.PRIMARY_LANGUAGE, "Java"),
                        tuple(RepositoryTechnologyAggregator.PRIMARY_FRAMEWORK, "Spring Boot"),
                        tuple(RepositoryTechnologyAggregator.FRAMEWORK_VERSION, "3.5.1"),
                        tuple(RepositoryTechnologyAggregator.BUILD_TOOL, "Maven"));
        assertThat(properties).hasSize(4);
        assertThat(properties.getFirst().supportingSignalCount()).isEqualTo(2);
    }

    @Test
    void omitsAnExactlyTiedPrimaryValueInsteadOfGuessing() {
        var properties = RepositoryTechnologyAggregator.aggregate(List.of(
                observation(TechnologyCategory.LANGUAGE, "Java", null, 100, "App.java"),
                observation(TechnologyCategory.LANGUAGE, "Kotlin", null, 100, "App.kt"),
                observation(TechnologyCategory.BUILD_TOOL, "Maven", null, 1, "pom.xml")));

        assertThat(properties)
                .extracting(RepositoryTechnologyAggregator.DetectedProperty::key)
                .containsExactly(RepositoryTechnologyAggregator.BUILD_TOOL);
    }

    @Test
    void omitsAConflictingFrameworkVersionWhenNeitherVersionDominates() {
        var properties = RepositoryTechnologyAggregator.aggregate(List.of(
                observation(
                        TechnologyCategory.FRAMEWORK,
                        "Spring Boot",
                        "3.4.2",
                        100,
                        "service-a/pom.xml"),
                observation(
                        TechnologyCategory.FRAMEWORK,
                        "Spring Boot",
                        "3.5.1",
                        100,
                        "service-b/pom.xml")));

        assertThat(properties)
                .extracting(RepositoryTechnologyAggregator.DetectedProperty::key)
                .containsExactly(RepositoryTechnologyAggregator.PRIMARY_FRAMEWORK);
    }

    @Test
    void omitsAFrameworkVersionWhenAnySelectedFrameworkEvidenceIsUnresolved() {
        var properties = RepositoryTechnologyAggregator.aggregate(List.of(
                observation(
                        TechnologyCategory.FRAMEWORK,
                        "Spring Boot",
                        "3.5.1",
                        100,
                        "service-a/pom.xml"),
                observation(
                        TechnologyCategory.FRAMEWORK,
                        "Spring Boot",
                        null,
                        100,
                        "service-b/pom.xml")));

        assertThat(properties)
                .extracting(RepositoryTechnologyAggregator.DetectedProperty::key)
                .containsExactly(RepositoryTechnologyAggregator.PRIMARY_FRAMEWORK);
    }

    private static RepositoryTechnologyAggregator.Observation observation(
            TechnologyCategory category,
            String name,
            String version,
            long weight,
            String path) {
        return new RepositoryTechnologyAggregator.Observation(
                UUID.nameUUIDFromBytes(path.getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                UUID.nameUUIDFromBytes(
                        ("commit:" + path).getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                "a".repeat(40),
                path,
                category,
                name,
                version,
                0.95,
                weight,
                1,
                "fixture-detector",
                "1");
    }

    private static org.assertj.core.groups.Tuple tuple(Object... values) {
        return org.assertj.core.groups.Tuple.tuple(values);
    }
}
