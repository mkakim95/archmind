package kz.kazdream.archmind.indexing.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.List;
import kz.kazdream.archmind.indexing.application.port.out.SourceScopeClassifier;
import kz.kazdream.archmind.indexing.application.port.out.SourceScopeClassifier.SourceRole;
import kz.kazdream.archmind.indexing.infrastructure.IndexingProperties;
import kz.kazdream.archmind.indexing.infrastructure.IndexingProperties.ScopeOverride;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.util.unit.DataSize;

class IndexingFileFilterTest {

    @Test
    void readsOverridesAlongsideShippedExclusions() throws IOException {
        var environment = new MockEnvironment()
                .withProperty("archmind.indexing.exclusions.scope-overrides[0].pattern", "custom/**")
                .withProperty("archmind.indexing.exclusions.scope-overrides[0].role", "TEST");
        new YamlPropertySourceLoader().load("application.yml", new ClassPathResource("application.yml"))
                .forEach(source -> environment.getPropertySources().addLast(source));
        var policy = Binder.get(environment).bind("archmind.indexing", IndexingProperties.class).get();
        var filter = IndexingFileFilter.from(policy.exclusions());
        assertThat(filter.accepts("custom/A")).isFalse();
        assertThat(filter.accepts("src/A")).isTrue();
        assertThat(filter.accepts("src/A.png")).isFalse();
    }

    @Test
    void excludesNonProductionRolesAndKeepsUncertainCoverageExplicit() {
        SourceScopeClassifier classifier = path -> SourceRole.valueOf(path);
        var filter = IndexingFileFilter.from(IndexingProperties.Exclusions.none(), List.of(classifier));
        assertThat(filter.accepts("TEST")).isFalse();
        assertThat(filter.accepts("GENERATED")).isFalse();
        assertThat(filter.accepts("EXAMPLE")).isFalse();
        assertThat(filter.accepts("PRODUCTION")).isTrue();
        assertThat(filter.accepts("UNKNOWN")).isTrue();
        assertThat(filter.role("UNKNOWN")).isEqualTo(SourceRole.UNKNOWN);
    }

    @Test
    void firstExplicitScopeOverrideWinsButCannotBypassHardExclusions() {
        var rules = new IndexingProperties.Exclusions(List.of("**/private/**"), List.of("png"), null, List.of(
                new ScopeOverride("custom/public/**", SourceRole.PRODUCTION),
                new ScopeOverride("custom/**", SourceRole.TEST)));
        List<SourceScopeClassifier> classifiers = List.of(path -> SourceRole.GENERATED);
        var filter = IndexingFileFilter.from(rules, classifiers);
        assertThat(filter.accepts("custom/public/A")).isTrue();
        assertThat(filter.accepts("custom/public/private/A")).isFalse();
        assertThat(filter.accepts("custom/public/A.png")).isFalse();
        assertThat(filter.role("custom/A")).isEqualTo(SourceRole.TEST);
        assertThat(filter.accepts("other/A")).isFalse();
        assertThat(filter.signature()).isNotEqualTo(IndexingFileFilter.from(
                new IndexingProperties.Exclusions(rules.pathPatterns(), rules.extensions(), null,
                        rules.scopeOverrides().reversed()), classifiers).signature());
    }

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
