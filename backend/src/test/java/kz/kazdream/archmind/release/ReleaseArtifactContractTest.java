package kz.kazdream.archmind.release;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.Test;

class ReleaseArtifactContractTest {

    private static final List<String> PROHIBITED_DEPENDENCIES = List.of(
            "spring-boot-starter-security",
            "spring-security",
            "neo4j",
            "mongodb",
            "redis",
            "elasticsearch",
            "pinecone",
            "qdrant",
            "weaviate",
            "milvus");

    @Test
    void packagesOneSpringApplicationForTheCorporateJavaPipeline() throws IOException {
        Path root = Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize();
        String pom = Files.readString(root.resolve("pom.xml")).toLowerCase(Locale.ROOT);
        String dockerfile = Files.readString(root.resolve("Dockerfile"));
        String pipeline = Files.readString(root.resolve(".gitlab-ci.yml"));
        String application = Files.readString(root.resolve("backend/src/main/resources/application.yml"));

        assertThat(PROHIBITED_DEPENDENCIES)
                .allSatisfy(dependency -> assertThat(pom).doesNotContain(dependency));
        assertThat(pom)
                .contains("<java.version>21</java.version>")
                .contains("<artifactid>spring-boot-starter-actuator</artifactid>")
                .contains("<artifactid>micrometer-registry-prometheus</artifactid>");
        assertThat(dockerfile)
                .contains(
                        "FROM harbor.pulsar.kazdream.kz/general/maven:3.9 AS build",
                        "FROM harbor.pulsar.kazdream.kz/general/openjdk:21",
                        "ENV JAVA_OPTS=\"\"",
                        "COPY --from=build target/*.jar app.jar");
        assertThat(dockerfile.lines().filter(line -> line.startsWith("ENTRYPOINT ")))
                .singleElement()
                .isEqualTo("ENTRYPOINT exec java $JAVA_OPTS -Djava.security.egd=file:/dev/./urandom "
                        + "-XX:+ExitOnOutOfMemoryError -jar /app.jar");
        assertThat(pipeline)
                .contains(
                        "IMAGE_NAME: harbor.pulsar.kazdream.kz/antifraud/archmind",
                        "APP_NAME: archmind",
                        "JAVA_HEAP_XMS: 128",
                        "JAVA_HEAP_XMX: 512",
                        "MAVEN_VERSION: 3.9",
                        "project: pulsar/devops/ci-cd",
                        "file: 'pipelines/pipeline-java.yml'");
        assertThat(application)
                .contains(
                        "context-path: /archmind",
                        "include: health,info,metrics,prometheus",
                        "probes:");
        assertThat(root.resolve("compose.release.yml")).doesNotExist();
        assertThat(root.resolve(".env.example")).doesNotExist();
        assertThat(getClass().getClassLoader().getResource("static/index.html")).isNotNull();

        List<Path> sourceFiles;
        try (var paths = Files.walk(root.resolve("backend/src/main/java"))) {
            sourceFiles = paths.filter(Files::isRegularFile).toList();
        }
        assertThat(sourceFiles)
                .filteredOn(path -> path.getFileName().toString().endsWith(".java"))
                .filteredOn(path -> fileContains(path, "@SpringBootApplication"))
                .singleElement()
                .satisfies(path -> assertThat(path.getFileName().toString())
                        .isEqualTo("ArchMindApplication.java"));
        assertThat(sourceFiles).noneMatch(path -> path.getFileName().toString().endsWith(".go"));

        try (var paths = Files.walk(root, 5)) {
            assertThat(paths
                            .filter(Files::isRegularFile)
                            .filter(path -> !excluded(root, path))
                            .filter(ReleaseArtifactContractTest::looksLikeKubernetesDeployment)
                            .toList())
                    .as("ArchMind must not ship Kubernetes deployment files")
                    .isEmpty();
        }
    }

    @Test
    void requiresLiveRootAndServicesApiReadinessBeforeEveryBrowserSmoke() throws IOException {
        Path root = Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize();
        String releaseGate = Files.readString(root.resolve("scripts/verify-mvp-release.sh"));

        int externalUrlValidation = releaseGate.indexOf("ARCHMIND_BASE_URL must start with http:// or https://");
        int readinessCall = releaseGate.lastIndexOf("verify_live_http_target \"$ARCHMIND_BASE_URL\"");
        int browserSmoke = releaseGate.indexOf("Running real-browser tests against");

        assertThat(externalUrlValidation).isGreaterThanOrEqualTo(0);
        assertThat(readinessCall).isGreaterThan(externalUrlValidation).isLessThan(browserSmoke);
        assertThat(releaseGate)
                .contains(
                        "--connect-timeout 2 --max-time 5",
                        "\"$base_url/\"",
                        "\"$base_url/api/services\"",
                        "--write-out '%{content_type}'",
                        "[[ \"$api_content_type\" == application/json* ]]",
                        "JSON.parse(fs.readFileSync(process.argv[1], \"utf8\"))",
                        "Array.isArray(value)");
    }

    private static boolean fileContains(Path path, String value) {
        try {
            return Files.readString(path).contains(value);
        } catch (IOException exception) {
            throw new IllegalStateException("cannot inspect " + path, exception);
        }
    }

    private static boolean excluded(Path root, Path path) {
        Path relative = root.relativize(path);
        if (relative.getNameCount() == 0) {
            return false;
        }
        String first = relative.getName(0).toString();
        return first.equals("target")
                || first.equals(".git")
                || relative.toString().contains("frontend/node_modules")
                || relative.toString().contains("backend/src/test/resources");
    }

    private static boolean looksLikeKubernetesDeployment(Path path) {
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        if (!(name.endsWith(".yaml") || name.endsWith(".yml"))) {
            return false;
        }
        try {
            String content = Files.readString(path).toLowerCase(Locale.ROOT);
            return content.contains("apiversion:")
                    && (content.contains("kind: deployment")
                            || content.contains("kind: statefulset")
                            || content.contains("kind: service"));
        } catch (IOException exception) {
            throw new IllegalStateException("cannot inspect " + path, exception);
        }
    }
}
