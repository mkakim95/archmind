package kz.kazdream.archmind.indexing.domain.analysis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class IndexingFileInputTest {

    private static final String COMMIT = "b".repeat(40);

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            "class App {}",
            "// éè accented",
            "// схема Казакстан",
            "// 🚀 deploy",
            "// \ud800 lone high surrogate",
            "// \udc00 lone low surrogate",
            "// 🚀\ud800 pair then lone"})
    void reportsTheEncodedSizeTheDatabaseColumnWouldHaveStored(String content) {
        assertThat(input("src/App.java", content).byteSize())
                .isEqualTo(content.getBytes(StandardCharsets.UTF_8).length);
    }

    @Test
    void answersTheSameDerivedFactsOnEveryAsk() {
        IndexingFileInput file = input("src/App.java", "class App {}");

        assertThat(file.contentHash())
                .isEqualTo(file.contentHash())
                .isEqualTo(ContentDigest.sha256("class App {}"));
        assertThat(file.isBinary()).isFalse();
        assertThat(file.byteSize()).isEqualTo(file.byteSize()).isEqualTo(12);
    }

    @Test
    void treatsContentWithANulByteAsBinary() {
        assertThat(input("assets/icon.png", "PNG\u0000\u001a").isBinary()).isTrue();
    }

    @Test
    void rejectsIdentityThatCannotBeTracedBackToARepositoryFile() {
        assertThatThrownBy(() -> input("../outside/App.java", "x"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("repository-relative");
        assertThatThrownBy(() -> input("/absolute/App.java", "x"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("repository-relative");
        assertThatThrownBy(() -> new IndexingFileInput(
                UUID.randomUUID(), UUID.randomUUID(), "main", "src/App.java", "NOTASHA", "x"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Git SHA");
    }

    @Test
    void neverPutsFileContentIntoItsOwnDescription() {
        String content = "password=fixture-secret";

        assertThat(input("src/App.java", content).toString())
                .contains("src/App.java")
                .doesNotContain(content);
    }

    private static IndexingFileInput input(String path, String content) {
        return new IndexingFileInput(
                UUID.randomUUID(), UUID.randomUUID(), "main", path, COMMIT, content);
    }
}
