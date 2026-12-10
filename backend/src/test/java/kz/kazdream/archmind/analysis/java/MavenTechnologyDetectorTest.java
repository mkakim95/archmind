package kz.kazdream.archmind.analysis.java;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.indexing.domain.technology.TechnologyCategory;
import org.junit.jupiter.api.Test;

class MavenTechnologyDetectorTest {

    private final MavenTechnologyDetector detector = new MavenTechnologyDetector();

    @Test
    void detectsSpringBootParentAndLiteralVersion() {
        String pom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                  <modelVersion>4.0.0</modelVersion>
                  <parent>
                    <groupId>org.springframework.boot</groupId>
                    <artifactId>spring-boot-starter-parent</artifactId>
                    <version>3.5.1</version>
                  </parent>
                  <artifactId>source-service</artifactId>
                </project>
                """;

        var detection = detector.detect(input("pom.xml", pom));

        assertBuildAndBoot(detection, "3.5.1");
        assertThat(frameworkSignal(detection).sourceLine()).isEqualTo(5);
    }

    @Test
    void resolvesOnlyBoundedSamePomPropertiesIncludingChains() {
        String pom = """
                <project>
                  <modelVersion>4.0.0</modelVersion>
                  <parent>
                    <groupId>org.springframework.boot</groupId>
                    <artifactId>spring-boot-starter-parent</artifactId>
                    <version>${spring-boot.version}</version>
                  </parent>
                  <properties>
                    <spring-boot.version>${platform.version}</spring-boot.version>
                    <platform.version>3.4.7</platform.version>
                  </properties>
                </project>
                """;

        assertBuildAndBoot(detector.detect(input("pom.xml", pom)), "3.4.7");
    }

    @Test
    void detectsBootBomAndStarterButOmitsUnresolvedOrConflictingVersions() {
        String bom = """
                <project>
                  <dependencyManagement>
                    <dependencies>
                      <dependency>
                        <groupId>org.springframework.boot</groupId>
                        <artifactId>spring-boot-dependencies</artifactId>
                        <version>${boot.version}</version>
                        <type>pom</type>
                        <scope>import</scope>
                      </dependency>
                    </dependencies>
                  </dependencyManagement>
                  <properties><boot.version>3.3.9</boot.version></properties>
                </project>
                """;
        String unresolved = """
                <project>
                  <parent>
                    <groupId>org.springframework.boot</groupId>
                    <artifactId>spring-boot-starter-parent</artifactId>
                    <version>${external.boot.version}</version>
                  </parent>
                  <dependencies>
                    <dependency>
                      <groupId>org.springframework.boot</groupId>
                      <artifactId>spring-boot-starter-web</artifactId>
                    </dependency>
                  </dependencies>
                  <properties>
                    <external.boot.version>${other.boot.version}</external.boot.version>
                    <other.boot.version>${external.boot.version}</other.boot.version>
                  </properties>
                </project>
                """;
        String conflict = """
                <project>
                  <parent>
                    <groupId>org.springframework.boot</groupId>
                    <artifactId>spring-boot-starter-parent</artifactId>
                    <version>3.4.1</version>
                  </parent>
                  <build><plugins><plugin>
                    <groupId>org.springframework.boot</groupId>
                    <artifactId>spring-boot-maven-plugin</artifactId>
                    <version>3.5.0</version>
                  </plugin></plugins></build>
                </project>
                """;

        assertBuildAndBoot(detector.detect(input("module/pom.xml", bom)), "3.3.9");
        assertBuildAndBoot(detector.detect(input("module/pom.xml", unresolved)), null);
        assertBuildAndBoot(detector.detect(input("module/pom.xml", conflict)), null);
    }

    @Test
    void versionEvidenceSkipsAnUnrelatedSameArtifactDeclaration() {
        String pom = """
                <project>
                  <dependencies>
                    <dependency>
                      <groupId>com.example.testing</groupId>
                      <artifactId>spring-boot-starter-web</artifactId>
                    </dependency>
                    <dependency>
                      <groupId>org.springframework.boot</groupId>
                      <artifactId>spring-boot-starter-web</artifactId>
                      <version>3.5.2</version>
                    </dependency>
                  </dependencies>
                </project>
                """;

        var detection = detector.detect(input("pom.xml", pom));

        assertBuildAndBoot(detection, "3.5.2");
        assertThat(frameworkSignal(detection).sourceLine()).isEqualTo(9);
    }

    @Test
    void plainSpringMalformedAndXxePomsNeverInventSpringBoot() {
        String plainSpring = """
                <project>
                  <dependencies><dependency>
                    <groupId>org.springframework</groupId>
                    <artifactId>spring-context</artifactId>
                    <version>6.2.0</version>
                  </dependency></dependencies>
                </project>
                """;
        String malformed = """
                <project><parent>
                  <groupId>org.springframework.boot</groupId>
                  <artifactId>spring-boot-starter-parent</artifactId>
                  <version>3.5.1</version>
                """;
        String xxe = """
                <?xml version="1.0"?>
                <!DOCTYPE project [<!ENTITY xxe SYSTEM "file:///etc/passwd">]>
                <project>
                  <name>&xxe;</name>
                  <parent>
                    <groupId>org.springframework.boot</groupId>
                    <artifactId>spring-boot-starter-parent</artifactId>
                    <version>3.5.1</version>
                  </parent>
                </project>
                """;
        String testOnly = """
                <project>
                  <dependencies><dependency>
                    <groupId>org.springframework.boot</groupId>
                    <artifactId>spring-boot-starter-test</artifactId>
                    <scope>test</scope>
                  </dependency></dependencies>
                  <build><pluginManagement><plugins><plugin>
                    <groupId>org.springframework.boot</groupId>
                    <artifactId>spring-boot-maven-plugin</artifactId>
                  </plugin></plugins></pluginManagement></build>
                </project>
                """;

        assertMavenOnly(detector.detect(input("pom.xml", plainSpring)));
        assertMavenOnly(detector.detect(input("pom.xml", malformed)));
        assertMavenOnly(detector.detect(input("pom.xml", xxe)));
        assertMavenOnly(detector.detect(input("pom.xml", testOnly)));
    }

    @Test
    void aNonMavenManifestIsUnsupported() {
        assertThat(detector.detect(input(
                        "package.json",
                        "{\"dependencies\":{\"spring-boot\":\"3.5.1\"}}"))
                .signals())
                .isEmpty();
    }

    private static void assertBuildAndBoot(
            kz.kazdream.archmind.indexing.domain.technology.FileTechnologyDetection detection,
            String version) {
        assertThat(detection.signals())
                .extracting(signal -> signal.candidate().name())
                .containsExactly("Maven", "Spring Boot");
        assertThat(frameworkSignal(detection).candidate().version()).isEqualTo(version);
    }

    private static void assertMavenOnly(
            kz.kazdream.archmind.indexing.domain.technology.FileTechnologyDetection detection) {
        assertThat(detection.signals())
                .extracting(signal -> signal.candidate().name())
                .containsExactly("Maven");
    }

    private static kz.kazdream.archmind.indexing.domain.technology.TechnologyDetectionSignal
            frameworkSignal(
                    kz.kazdream.archmind.indexing.domain.technology.FileTechnologyDetection detection) {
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
                "c".repeat(40),
                content);
    }
}
