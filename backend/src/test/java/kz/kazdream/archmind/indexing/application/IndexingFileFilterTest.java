package kz.kazdream.archmind.indexing.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import kz.kazdream.archmind.indexing.infrastructure.IndexingProperties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.unit.DataSize;

class IndexingFileFilterTest {

    @Test
    void excludesConfiguredGlobsAndExtensionsAndIndexesEverythingElse() {
        IndexingFileFilter filter = IndexingFileFilter.from(new IndexingProperties.Exclusions(
                List.of("**/node_modules/**", "**/dist/**", "**/*.min.js", "**/package-lock.json"),
                List.of("png", ".svg"),
                DataSize.ofKilobytes(1)));

        assertThat(filter.accepts("src/main/java/App.java")).isTrue();
        assertThat(filter.accepts("package.json")).isTrue();
        // A glob matches at any depth, including the repository root.
        assertThat(filter.accepts("package-lock.json")).isFalse();
        assertThat(filter.accepts("web/package-lock.json")).isFalse();
        assertThat(filter.accepts("node_modules/left-pad/index.js")).isFalse();
        assertThat(filter.accepts("web/app/node_modules/left-pad/index.js")).isFalse();
        assertThat(filter.accepts("web/dist/app.js")).isFalse();
        assertThat(filter.accepts("web/app.min.js")).isFalse();
        // Extensions are normalized and matched case-insensitively, with or without the dot.
        assertThat(filter.accepts("docs/diagram.PNG")).isFalse();
        assertThat(filter.accepts("docs/diagram.svg")).isFalse();
        assertThat(filter.accepts("src/Png.java")).isTrue();
    }

    @Test
    void indexesEveryPathAndSizeWhenNothingIsExcluded() {
        IndexingFileFilter filter = IndexingFileFilter.from(IndexingProperties.Exclusions.none());

        assertThat(filter.accepts("node_modules/left-pad/index.js")).isTrue();
        assertThat(filter.acceptsSize("x".repeat(10_000_000))).isTrue();
    }

    @Test
    void appliesTheSizeLimitAsALowerBoundOnTheEncodedFile() {
        IndexingFileFilter filter = IndexingFileFilter.from(new IndexingProperties.Exclusions(
                List.of(), List.of(), DataSize.ofBytes(10)));

        assertThat(filter.acceptsSize("0123456789")).isTrue();
        assertThat(filter.acceptsSize("01234567890")).isFalse();
        // Multibyte text is never shorter encoded than decoded, so exceeding the limit in
        // characters is enough to exclude it.
        assertThat(filter.acceptsSize("ключевое-слово")).isFalse();
    }

    @Test
    void treatsAZeroSizeLimitAsNoLimitSoAFileOfAnySizeIsIndexed() {
        IndexingFileFilter filter = IndexingFileFilter.from(new IndexingProperties.Exclusions(
                List.of("**/dist/**"), List.of(), DataSize.ofBytes(0)));

        assertThat(filter.acceptsSize("x".repeat(1_000_000))).isTrue();
        assertThat(filter.accepts("web/dist/app.js")).isFalse();
    }

    @Test
    void bindsTheShippedDefaultsFromConfigurationRatherThanFromCode() {
        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withUserConfiguration(IndexingPropertiesConfiguration.class)
                .run(context -> {
                    IndexingProperties.Exclusions exclusions =
                            context.getBean(IndexingProperties.class).exclusions();
                    IndexingFileFilter filter = IndexingFileFilter.from(exclusions);

                    // The comma-separated defaults reach the filter as separate rules.
                    assertThat(exclusions.pathPatterns()).contains("**/node_modules/**");
                    assertThat(exclusions.extensions()).contains(".svg");
                    assertThat(filter.accepts("web/node_modules/left-pad/index.js")).isFalse();
                    assertThat(filter.accepts("web/package-lock.json")).isFalse();
                    assertThat(filter.accepts("web/dist/app.bundle.js")).isFalse();
                    assertThat(filter.accepts("target/classes/App.class")).isFalse();
                    assertThat(filter.accepts("docs/architecture.svg")).isFalse();
                    assertThat(filter.accepts("src/main/java/App.java")).isTrue();
                    assertThat(filter.accepts("src/main/resources/schema.sql")).isTrue();
                    assertThat(filter.accepts("build.gradle")).isTrue();
                    assertThat(filter.accepts("pom.xml")).isTrue();

                    // A repository that fails wholesale still aborts; one bad file does not.
                    IndexingProperties.FileFailureTolerance tolerance =
                            context.getBean(IndexingProperties.class).fileFailureTolerance();
                    assertThat(tolerance.exceeded(1, 400)).isFalse();
                    assertThat(tolerance.exceeded(80, 400)).isTrue();
                });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(IndexingProperties.class)
    static class IndexingPropertiesConfiguration {}
}
