package kz.kazdream.archmind.analysis.java;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import kz.kazdream.archmind.indexing.application.TechnologyDetectionPipeline;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.indexing.domain.technology.RepositoryTechnologyAggregator;
import kz.kazdream.archmind.indexing.domain.technology.RepositoryTechnologyAggregator.Observation;
import kz.kazdream.archmind.indexing.domain.technology.TechnologyCategory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class SourceLanguageTechnologyDetectorTest {

    private final SourceLanguageTechnologyDetector detector =
            new SourceLanguageTechnologyDetector();

    @Test
    void weightsJavaLanguageByExactUtf8SourceBytes() {
        String source = "class Café {}\n";
        IndexingFileInput file = input("src/main/java/example/Café.JAVA", source);

        var detection = detector.detect(file);

        assertThat(detection.signals()).singleElement().satisfies(signal -> {
            assertThat(signal.candidate().category()).isEqualTo(TechnologyCategory.LANGUAGE);
            assertThat(signal.candidate().name()).isEqualTo("Java");
            assertThat(signal.candidate().version()).isNull();
            assertThat(signal.dominanceWeight())
                    .isEqualTo(source.getBytes(StandardCharsets.UTF_8).length);
            assertThat(signal.confidence()).isEqualTo(1);
            assertThat(signal.sourceLine()).isNull();
        });
    }

    @ParameterizedTest
    @MethodSource("excludedJavaPaths")
    void excludesGeneratedVendoredAndBuildOutputPaths(String path) {
        assertThat(detector.supports(input(path, "class Generated {}"))).isFalse();
        assertThat(detector.detect(input(path, "class Generated {}")).signals()).isEmpty();
    }

    @Test
    void doesNotUseAnEmptyExtensionOnlyFileAsLanguageEvidence() {
        assertThat(detector.supports(input("src/main/java/Empty.java", ""))).isTrue();
        assertThat(detector.detect(input("src/main/java/Empty.java", "")).signals()).isEmpty();
    }

    @Test
    void doesNotMistakeANamespaceNamedBuildForGeneratedOutput() {
        assertThat(detector.detect(input(
                        "src/main/java/com/example/build/Builder.java",
                        "package com.example.build; class Builder {}"))
                .signals())
                .singleElement()
                .satisfies(signal -> assertThat(signal.candidate().name()).isEqualTo("Java"));
        assertThat(detector.detect(input(
                        "cmd/build/main.go",
                        "package main"))
                .signals())
                .singleElement()
                .satisfies(signal -> assertThat(signal.candidate().name()).isEqualTo("Go"));
    }

    @ParameterizedTest
    @MethodSource("commonSourceLanguages")
    void recognizesCommonSourceExtensionsWithoutPuttingThemInTheCoreModel(
            String path,
            String expectedLanguage) {
        var detection = detector.detect(input(path, "source"));

        assertThat(detection.signals()).singleElement().satisfies(signal -> {
            assertThat(signal.candidate().category()).isEqualTo(TechnologyCategory.LANGUAGE);
            assertThat(signal.candidate().name()).isEqualTo(expectedLanguage);
        });
    }

    @Test
    void excludesKotlinGradleScriptsFromLanguageEvidence() {
        assertThat(detector.detect(input(
                        "build.gradle.kts",
                        "plugins { kotlin(\"jvm\") version \"2.2.0\" }"))
                .signals())
                .isEmpty();
        assertThat(detector.detect(input(
                        "settings.gradle.kts",
                        "rootProject.name = \"source-service\""))
                .signals())
                .isEmpty();
    }

    @Test
    void pipelineSignalsAllowTheAggregatorToPublishOnlyTheByteDominantLanguage() {
        TechnologyDetectionPipeline pipeline =
                new TechnologyDetectionPipeline(List.of(detector));
        IndexingFileInput java = input("src/main/java/App.java", "class App {}");
        IndexingFileInput typeScript = input(
                "src/ui/App.ts",
                "export const resource = {\n"
                        + "  id: \"resource-1\",\n"
                        + "  enabled: true,\n"
                        + "};\n");
        List<Observation> observations = Stream.of(java, typeScript)
                .flatMap(file -> pipeline.detect(file).signals().stream()
                        .map(signal -> new Observation(
                                UUID.nameUUIDFromBytes(file.path().getBytes(StandardCharsets.UTF_8)),
                                UUID.nameUUIDFromBytes(file.commitSha().getBytes(StandardCharsets.UTF_8)),
                                file.commitSha(),
                                file.path(),
                                signal.candidate().category(),
                                signal.candidate().name(),
                                signal.candidate().version(),
                                signal.confidence(),
                                signal.dominanceWeight(),
                                signal.sourceLine(),
                                signal.detectorName(),
                                signal.detectorVersion())))
                .toList();

        var properties = RepositoryTechnologyAggregator.aggregate(observations);

        assertThat(properties)
                .extracting(
                        RepositoryTechnologyAggregator.DetectedProperty::key,
                        RepositoryTechnologyAggregator.DetectedProperty::value)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(
                        RepositoryTechnologyAggregator.PRIMARY_LANGUAGE,
                        "TypeScript"));
    }

    private static Stream<String> excludedJavaPaths() {
        return Stream.of(
                "target/generated-sources/App.java",
                "build/classes/App.java",
                "out/App.java",
                "vendor/library/App.java",
                "src/generated/App.java",
                "node_modules/example/App.java");
    }

    private static Stream<Arguments> commonSourceLanguages() {
        return Stream.of(
                Arguments.of("src/App.java", "Java"),
                Arguments.of("src/App.kt", "Kotlin"),
                Arguments.of("src/App.kts", "Kotlin"),
                Arguments.of("src/App.tsx", "TypeScript"),
                Arguments.of("src/App.js", "JavaScript"),
                Arguments.of("src/app.py", "Python"),
                Arguments.of("cmd/app.go", "Go"),
                Arguments.of("src/lib.rs", "Rust"),
                Arguments.of("src/App.cs", "C#"),
                Arguments.of("src/app.c", "C"),
                Arguments.of("src/app.cpp", "C++"),
                Arguments.of("lib/app.rb", "Ruby"),
                Arguments.of("src/app.php", "PHP"),
                Arguments.of("Sources/App.swift", "Swift"),
                Arguments.of("src/App.scala", "Scala"));
    }

    private static IndexingFileInput input(String path, String content) {
        return new IndexingFileInput(
                UUID.fromString("10000000-0000-0000-0000-000000000001"),
                UUID.fromString("20000000-0000-0000-0000-000000000001"),
                "main",
                path,
                "b".repeat(40),
                content);
    }
}
