package kz.kazdream.archmind.indexing.application.port.in;

import java.util.UUID;

/**
 * Step 7 calls this in-process port after all durable chunk embeddings for a
 * job are READY. Step 4 deliberately installs no provider caller.
 */
public interface EmbeddingJobHandlerPort {

    void complete(UUID jobId);

    void fail(UUID jobId, String failureSummary);
}
