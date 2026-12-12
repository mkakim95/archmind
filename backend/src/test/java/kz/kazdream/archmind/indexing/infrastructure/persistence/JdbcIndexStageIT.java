package kz.kazdream.archmind.indexing.infrastructure.persistence;

import static org.assertj.core.api.Assertions.*;

import java.time.Instant;
import java.util.UUID;
import kz.kazdream.archmind.indexing.domain.IndexingProgress;
import kz.kazdream.archmind.indexing.domain.analysis.*;
import kz.kazdream.archmind.indexing.domain.technology.FileTechnologyDetection;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.ObjectMapper;

class JdbcIndexStageIT extends IndexDatabase {
    @Test
    void reclaimFencesTheFirstWriterAndDiscardsOnlyItsStage() {
        tx.executeWithoutResult(status -> jobs.accept(incremental(A, B), Instant.now()));
        var first = claim();
        String path = "src/example.txt";
        assertThat(stage.tryDelete(first.id(), first.claimToken(), path)).isTrue();
        assertThat(jdbc.sql("SELECT path FROM indexed_file WHERE retired_at IS NULL")
                .query(String.class).list()).containsExactly(path);
        jdbc.sql("UPDATE indexing_job SET heartbeat_at = now() - interval '1 hour'").update();
        assertThat(stage.tryDelete(first.id(), first.claimToken(), path)).isFalse();
        var second = claim();
        assertThat(second.claimToken()).isNotNull().isNotEqualTo(first.claimToken());
        assertThat(jdbc.sql("SELECT count(*) FROM index_stage").query(Integer.class).single()).isZero();
        assertThat(stage.tryDelete(first.id(), first.claimToken(), path)).isFalse();
        assertThatThrownBy(() -> jobs.heartbeat(first.id(), first.claimToken(), IndexingProgress.started(1),
                Instant.now())).isInstanceOf(IllegalStateException.class);
        assertThat(stage.tryDelete(second.id(), second.claimToken(), path)).isTrue();
        assertThat(stage.tryReplace(second.id(), second.claimToken(), path, "{}")).isTrue();
        assertThat(stage.tryDelete(second.id(), second.claimToken(), path)).isTrue();
        assertThat(jdbc.sql("SELECT action FROM index_stage").query(String.class).list()).containsExactly("REPLACE");
        jobs.requestCancellation(second.id(), Instant.now());
        assertThat(stage.tryDelete(second.id(), second.claimToken(), path)).isFalse();
        jobs.markCancelled(second.id(), second.claimToken(), IndexingProgress.started(1), Instant.now());
        assertThat(jdbc.sql("SELECT count(*) FROM index_stage").query(Integer.class).single()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"A.java", "application.properties", "asyncapi.yaml"})
    void payloadRoundTripsOnlyDerivedData(String path) {
        var mapper = new ObjectMapper();
        var file = new IndexingFileInput(service, UUID.randomUUID(), "main", path, A, "password=secret-value");
        var payload = StagedReplacement.of(file, "parser", FileAnalysisResult.empty(),
                FileTechnologyDetection.empty(path));
        String json = mapper.writeValueAsString(payload);
        assertThat(json).doesNotContain("secret-value", "password");
        assertThat(mapper.readValue(json, StagedReplacement.class)).isEqualTo(payload);
        assertThatThrownBy(() -> mapper.readValue(json.replace("\"version\":1", "\"version\":9"),
                StagedReplacement.class)).hasRootCauseInstanceOf(IllegalArgumentException.class);
    }
}
