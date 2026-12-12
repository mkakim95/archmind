package kz.kazdream.archmind.indexing.application.port.out;

import java.util.List;
import java.util.UUID;
import kz.kazdream.archmind.indexing.domain.IndexingJob;

public interface IndexStage {
    boolean tryDelete(UUID jobId, UUID claimToken, String path);
    boolean tryReplace(UUID jobId, UUID claimToken, String path, String payloadJson);
    void lockForPublication(IndexingJob job);
    List<Entry> page(UUID jobId, UUID claimToken, Action action, String afterPath);

    enum Action { DELETE, REPLACE }
    record Entry(String path, String payloadJson) {}
}
