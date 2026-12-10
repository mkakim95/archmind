package kz.kazdream.archmind.knowledge.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import kz.kazdream.archmind.knowledge.domain.CodeChunk;
import kz.kazdream.archmind.knowledge.domain.EmbeddingLifecycle;
import kz.kazdream.archmind.knowledge.domain.EmbeddingStatus;

public interface ChunkRepository {

    CodeChunk save(CodeChunk chunk);

    List<CodeChunk> searchText(UUID serviceId, String query, int limit);

    EmbeddingLifecycle saveEmbeddingLifecycle(EmbeddingLifecycle embedding);

    boolean transitionEmbedding(
            UUID embeddingId,
            EmbeddingStatus expected,
            EmbeddingStatus next,
            Instant transitionedAt,
            String error,
            float[] vector);
}
