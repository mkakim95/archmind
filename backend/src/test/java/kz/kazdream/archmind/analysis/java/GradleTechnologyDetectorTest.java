package kz.kazdream.archmind.analysis.java;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.indexing.domain.technology.FileTechnologyDetection;
import kz.kazdream.archmind.indexing.domain.technology.TechnologyCategory;
import kz.kazdream.archmind.indexing.domain.technology.TechnologyDetectionSignal;
import org.junit.jupiter.api.Test;

class GradleTechnologyDetectorTest {

    private final GradleTechnologyDetector detector = new GradleTechnologyDetector();

    @Test
    void detectsGroovyAndKotlinSpringBootPluginsWithExactLiteralVersions() {
        String groovy = """
                plugins {
                    id 'java'
                    id 'org.springframework.boot' version '3.4.5'
                }
                """;
        String kotlin = """
                plugins {
                    java
                    id("org.springframework.boot") version "3.5.1"
                }
                """;

        assertBuildAndBoot(
                detector.detect(input("build.gradle", groovy)),
                "3.4.5");
        assertBuildAndBoot(
                detector.detect(input("build.gradle.kts", kotlin)),
                "3.5.1");
        assertBuildAndBoot(
                detector.detect(input(
                        "module/build.gradle.kts",
                        "plugins { id(\"org.springframework.boot\") version \"3.6.0\" }\n")),
                "3.6.0");
    }

    @Test
    void detectsFrameworkButNeverInfersAnUnresolvedGradleVersion() {
        String script = """
                plugins {
                    id("org.springframework.boot") version libs.versions.springBoot
                }
                dependencies {
                    implementation("org.springframework.boot:spring-boot-starter-web:3.5.1")
                }
                """;

        assertBuildAndBoot(
                detector.detect(input("build.gradle.kts", script)),
                null);
    }

    @Test
    void recognizesLegacyPluginCoordinatesWithoutExecutingTheScript() {
        String script = """
                buildscript {
                    dependencies {
                        classpath("org.springframework.boot:spring-boot-gradle-plugin:3.3.8")
                    }
                }
                apply(plugin = "org.springframework.boot")
                """;

        assertBuildAndBoot(
                detector.detect(input("build.gradle.kts", script)),
                "3.3.8");
        assertBuildAndBoot(
                detector.detect(input(
                        "module/build.gradle",
                        "dependencies { implementation 'org.springframework.boot:"
                                + "spring-boot-starter-web:3.4.9' }\n")),
                "3.4.9");
    }

    @Test
    void commentsTripleQuotedTextAndArbitraryCoordinatesAreNotDeclarations() {
        String script = "\"\"\"\n"
                + "id(\"org.springframework.boot\") version \"9.9.9\"\n"
                + "\"\"\"\n"
                + "// id 'org.springframework.boot' version '9.9.9'\n"
                + "/* apply plugin: 'org.springframework.boot' */\n"
                + "val example = \"org.springframework.boot:spring-boot-starter-web:9.9.9\"\n"
                + "plugins { java }\n";

        assertGradleOnly(detector.detect(input("build.gradle.kts", script)));
    }

    @Test
    void plainAndUnknownManifestsDoNotInventAFramework() {
        assertGradleOnly(detector.detect(input(
                "build.gradle",
                "plugins { id 'java-library' }\n"
                        + "dependencies { testImplementation "
                        + "'org.springframework.boot:spring-boot-starter-test:3.5.1' }\n")));
        assertThat(detector.detect(input(
                        "settings.gradle",
                        "pluginManagement { repositories { gradlePluginPortal() } }"))
                .signals())
                .isEmpty();
    }

    private static void assertBuildAndBoot(
            FileTechnologyDetection detection,
            String version) {
        assertThat(detection.signals())
                .extracting(signal -> signal.candidate().name())
                .containsExactly("Gradle", "Spring Boot");
        assertThat(frameworkSignal(detection).candidate().version()).isEqualTo(version);
    }

    private static void assertGradleOnly(FileTechnologyDetection detection) {
        assertThat(detection.signals())
                .extracting(signal -> signal.candidate().name())
                .containsExactly("Gradle");
    }

    private static TechnologyDetectionSignal frameworkSignal(
            FileTechnologyDetection detection) {
        return detection.signals().stream()
                .filter(signal -> signal.candidate().category() == TechnologyCategory.FRAMEWORK)
                .findFirst()
                .orElseThrow();
    }

    private static IndexingFileInput input(String path, String content) {
        return new IndexingFileInput(
                UUID.fromString("10000000-0000-0000-0000-000000000001"),
                UUID.fromString("20000000-0000-0000-0000-000000000001"),
                "main",
                path,
                "d".repeat(40),
                content);
    }
}
