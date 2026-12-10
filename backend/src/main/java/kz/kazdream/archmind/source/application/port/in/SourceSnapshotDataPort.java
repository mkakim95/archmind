package kz.kazdream.archmind.source.application.port.in;

import kz.kazdream.archmind.source.domain.RepositoryCoordinates;
import kz.kazdream.archmind.source.domain.SourceRepositorySnapshot;

/** Commit-pinned full repository material used only by manual reindexing. */
public interface SourceSnapshotDataPort {

    SourceRepositorySnapshot load(RepositoryCoordinates repository, String commitSha);
}
