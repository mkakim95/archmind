package kz.kazdream.archmind.indexing.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import kz.kazdream.archmind.indexing.infrastructure.IndexingProperties;
import org.junit.jupiter.api.Test;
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
}
