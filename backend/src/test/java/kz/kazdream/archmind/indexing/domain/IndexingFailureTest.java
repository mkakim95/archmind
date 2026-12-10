package kz.kazdream.archmind.indexing.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class IndexingFailureTest {

    @Test
    void keepsTheSummaryAndDescribesTheCauseChainWithApplicationFrames() {
        RuntimeException failure = new IllegalStateException(
                "analyzer stopped on src/App.java", new NullPointerException("node was null"));

        IndexingFailure recorded = IndexingFailure.of("INDEXING_FAILURE:IllegalStateException", failure, true);

        assertThat(recorded.summary()).isEqualTo("INDEXING_FAILURE:IllegalStateException");
        assertThat(recorded.detail())
                .contains("IllegalStateException: analyzer stopped on src/App.java")
                .contains("Caused by: NullPointerException: node was null")
                .contains("\tat kz.kazdream.archmind.indexing.domain.IndexingFailureTest");
    }

    @Test
    void redactsCredentialsThatUpstreamMessagesCarry() {
        String message = "GET https://oauth2:glpat-abc123@gitlab.example.com/api/v4/projects"
                + "?private_token=abc123&ref=main failed, authorization: Bearer eyJhbGciOi.J9"
                + ", Authorization: token giteaSecretHex1234"
                + " for token ghp_0123456789ABCDEF";

        IndexingFailure recorded =
                IndexingFailure.of("SOURCE_ACCESS_DENIED", new IllegalStateException(message), true);

        assertThat(recorded.detail())
                .contains("https://***@gitlab.example.com")
                .contains("private_token=***")
                .contains("Bearer ***")
                .contains("Authorization: token ***")
                .contains("&ref=main")
                .doesNotContain("glpat-abc123")
                .doesNotContain("ghp_0123456789ABCDEF")
                .doesNotContain("giteaSecretHex1234")
                .doesNotContain("eyJhbGciOi.J9");
    }

    @Test
    void stopsAtTheConfiguredCauseDepthAndTruncatesLongDetail() {
        RuntimeException failure = new IllegalStateException("level 0");
        for (int level = 1; level < 8; level++) {
            failure = new IllegalStateException("level " + level, failure);
        }
        failure = new IllegalStateException("x".repeat(6_000), failure);

        IndexingFailure recorded = IndexingFailure.of("INDEXING_FAILURE:IllegalStateException", failure, true);

        assertThat(recorded.detail()).hasSize(4_001).endsWith("…");
        assertThat(recorded.detail()).doesNotContain("level 0");
    }

    @Test
    void keepsOnlyTheSummaryWhenDetailRecordingIsDisabled() {
        IndexingFailure recorded = IndexingFailure.of(
                "SOURCE_ACCESS_DENIED", new IllegalStateException("provider message"), false);

        assertThat(recorded.detail()).isNull();
        assertThat(IndexingFailure.of("EMBEDDING_FAILED").detail()).isNull();
    }

    @Test
    void rejectsABlankSummaryBecauseTheCatalogSwitchesOnIt() {
        assertThatThrownBy(() -> new IndexingFailure(" ", "detail"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(new IndexingFailure("SOURCE_ACCESS_DENIED", " ").detail()).isNull();
    }
}
