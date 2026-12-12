package kz.kazdream.archmind.indexing.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import kz.kazdream.archmind.indexing.domain.IndexingJob;
import kz.kazdream.archmind.indexing.domain.analysis.FileAnalysisResult;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.indexing.domain.analysis.StagedReplacement;
import kz.kazdream.archmind.indexing.domain.technology.FileTechnologyDetection;

public interface IndexingFileStore {

    String SNAPSHOT_VERSION_PREFIX = "snapshot-sha256:";

    /** Active declaration roots, including ones without extracted facts, and their supporting files. */
    List<String> findActiveSnapshotInputs(UUID repositoryId);

    Optional<CurrentFile> findCurrent(UUID repositoryId, String path);

    /**
     * @param current the active row for {@code file.path()} this replacement retires, as the caller
     *     already read it, or {@code null} when the path is not indexed yet. Deciding whether a file
     *     changed requires that row, so the caller always holds it by the time it gets here and the
     *     store must not read it again.
     */
    FileReplacement replace(
            IndexingJob job,
            IndexingFileInput file,
            CurrentFile current,
            String pathToRemove,
            String parserVersion,
            FileAnalysisResult analysis,
            FileTechnologyDetection technologyDetection,
            String embeddingModelIdentifier,
            Instant indexedAt);

    default FileReplacement replace(
            IndexingJob job,
            IndexingFileInput file,
            String pathToRemove,
            String parserVersion,
            FileAnalysisResult analysis,
            FileTechnologyDetection technologyDetection,
            String embeddingModelIdentifier,
            Instant indexedAt) {
        return replace(
                job,
                file,
                findCurrent(job.repositoryId(), file.path()).orElse(null),
                pathToRemove,
                parserVersion,
                analysis,
                technologyDetection,
                embeddingModelIdentifier,
                indexedAt);
    }

    default FileReplacement replace(
            IndexingJob job,
            IndexingFileInput file,
            String pathToRemove,
            String parserVersion,
            FileAnalysisResult analysis,
            String embeddingModelIdentifier,
            Instant indexedAt) {
        return replace(
                job,
                file,
                pathToRemove,
                parserVersion,
                analysis,
                FileTechnologyDetection.empty(file.path()),
                embeddingModelIdentifier,
                indexedAt);
    }

    FileReplacement replay(IndexingJob job, StagedReplacement change, String embeddingModelIdentifier, Instant indexedAt);

    boolean deletePath(UUID serviceId, UUID repositoryId, String path, Instant deletedAt);

    void removeUnsupportedFacts(UUID serviceId);

    List<String> findActivePaths(UUID repositoryId);

    record CurrentFile(UUID id, String contentHash, String parserVersion) {}

    record FileReplacement(UUID indexedFileId, int chunkCount) {}
}
