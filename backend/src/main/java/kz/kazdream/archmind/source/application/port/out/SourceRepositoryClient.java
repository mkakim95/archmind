package kz.kazdream.archmind.source.application.port.out;

import java.util.List;
import kz.kazdream.archmind.source.domain.RepositoryCoordinates;
import kz.kazdream.archmind.source.domain.SourceBranch;
import kz.kazdream.archmind.source.domain.SourceCommit;
import kz.kazdream.archmind.source.domain.SourceFileChange;
import kz.kazdream.archmind.source.domain.SourceProject;
import kz.kazdream.archmind.source.domain.SourceProvider;

/**
 * Read-only access to one hosting provider. Implementations translate the
 * provider REST dialect into the neutral source contracts and classify every
 * failure; provider credentials never leave the adapter.
 */
public interface SourceRepositoryClient {

    SourceProvider provider();

    /**
     * Resolves the repository addressed by {@link RepositoryCoordinates#repositoryUrl()}
     * and returns the provider's canonical identifiers for it. The numeric project
     * id in the coordinates may still be unresolved.
     */
    SourceProject getProject(RepositoryCoordinates repository);

    SourceBranch getBranch(RepositoryCoordinates repository, String branch);

    SourceCommit getCommit(RepositoryCoordinates repository, String commitSha);

    List<SourceFileChange> compare(RepositoryCoordinates repository, String beforeSha, String afterSha);

    /** Consumers can only use changes directly if the entire requested range is covered. */
    record Comparison(List<SourceFileChange> changes, boolean complete) {
        public Comparison {
            changes = List.copyOf(changes);
        }
    }

    default Comparison compareWithCoverage(RepositoryCoordinates repository, String beforeSha, String afterSha) {
        return new Comparison(compare(repository, beforeSha, afterSha), false);
    }

    /** Return the complete pinned tree, or throw if enumeration cannot prove coverage. */
    List<String> listFiles(RepositoryCoordinates repository, String commitSha);

    String readFile(RepositoryCoordinates repository, String path, String commitSha);
}
