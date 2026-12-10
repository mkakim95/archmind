package kz.kazdream.archmind.indexing.application.port.out;

import java.util.UUID;

public interface EmbeddingReadinessStore {

    boolean hasUnreadyEmbeddings(UUID jobId);
}
