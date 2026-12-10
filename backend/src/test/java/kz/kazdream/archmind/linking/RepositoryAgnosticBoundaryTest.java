package kz.kazdream.archmind.linking;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

class RepositoryAgnosticBoundaryTest {

    private static final Path MAIN = Path.of("backend/src/main/java");
    private static final Path LINKING = MAIN.resolve("kz/kazdream/archmind/linking");

    @Test
    void genericLinkingDomainAndApplicationDoNotImportCapabilityImplementations()
            throws IOException {
        List<Path> sources = javaSources(
                LINKING.resolve("domain"),
                LINKING.resolve("application"));

        assertThat(sources).isNotEmpty();
        for (Path source : sources) {
            String content = Files.readString(source);
            assertThat(content)
                    .as(source.toString())
                    .doesNotContain("kz.kazdream.archmind.analysis.java")
                    .doesNotContain("RepositoryAnalysisContext")
                    .doesNotContain("org.springframework")
                    .doesNotContain("org.apache.kafka")
                    .doesNotContain("java.sql")
                    .doesNotContain("org.springframework.jdbc");
        }
    }

    @Test
    void productionCodeDoesNotContainAcceptanceFixtureIdentities() throws IOException {
        for (Path source : javaSources(MAIN)) {
            String content = Files.readString(source);
            assertThat(content)
                    .as(source.toString())
                    .doesNotContain("source-service")
                    .doesNotContain("reporting-service")
                    .doesNotContain("resource.changed")
                    .doesNotContain("/api/resources")
                    .doesNotContain("application.resources");
        }
    }

    @Test
    void genericOrchestrationDoesNotSelectResolversByRepositoryOrServiceName()
            throws IOException {
        for (Path source : javaSources(LINKING.resolve("application"))) {
            String content = Files.readString(source);
            assertThat(content)
                    .as(source.toString())
                    .doesNotContain("repositoryName.equals")
                    .doesNotContain("serviceName.equals")
                    .doesNotContain("language.equals");
        }
    }

    private static List<Path> javaSources(Path... roots) throws IOException {
        java.util.ArrayList<Path> sources = new java.util.ArrayList<>();
        for (Path root : roots) {
            try (var walk = Files.walk(root)) {
                walk.filter(path -> path.toString().endsWith(".java"))
                        .sorted()
                        .forEach(sources::add);
            }
        }
        return List.copyOf(sources);
    }
}
