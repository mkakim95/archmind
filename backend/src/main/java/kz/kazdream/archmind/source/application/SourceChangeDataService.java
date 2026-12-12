package kz.kazdream.archmind.source.application;

import java.util.List;
import kz.kazdream.archmind.source.application.port.in.SourceChangeDataPort;
import kz.kazdream.archmind.source.application.port.in.SourceSnapshotDataPort;
import kz.kazdream.archmind.source.application.port.out.SourceClientException;
import kz.kazdream.archmind.source.application.port.out.SourceFailureType;
import kz.kazdream.archmind.source.application.port.out.SourceRepositoryClient;
import kz.kazdream.archmind.source.application.port.out.SourceRepositoryClient.Comparison;
import kz.kazdream.archmind.source.domain.RepositoryCoordinates;
import kz.kazdream.archmind.source.domain.SourceChangeEvent;
import kz.kazdream.archmind.source.domain.SourceChangeSet;
import kz.kazdream.archmind.source.domain.SourceCommit;
import kz.kazdream.archmind.source.domain.SourceRepositorySnapshot;
import org.springframework.stereotype.Service;

@Service
public class SourceChangeDataService implements SourceChangeDataPort, SourceSnapshotDataPort {

    private final SourceRepositoryClients clients;

    public SourceChangeDataService(SourceRepositoryClients clients) {
        this.clients = clients;
    }

    @Override
    public SourceChangeSet load(SourceChangeEvent event) {
        RepositoryCoordinates repository = event.repository();
        SourceRepositoryClient client = clients.forRepository(repository);
        var target = pinnedCommit(client, repository, event.afterSha());
        var comparison = comparison(client, event);
        return new SourceChangeSet(event, target, comparison.changes(), comparison.complete(),
                path -> client.readFile(repository, path, target.sha()));
    }

    private static Comparison comparison(SourceRepositoryClient client, SourceChangeEvent event) {
        if (event.beforeSha() == null) {
            return new Comparison(List.of(), false);
        }
        try {
            return client.compareWithCoverage(event.repository(), event.beforeSha(), event.afterSha());
        } catch (SourceClientException failure) {
            // A rewritten branch may have lost its old base. The target was verified separately.
            if (failure.failureType() == SourceFailureType.INVALID_REQUEST
                    || failure.failureType() == SourceFailureType.MALFORMED_RESPONSE) {
                return new Comparison(List.of(), false);
            }
            throw failure;
        }
    }

    @Override
    public SourceRepositorySnapshot load(RepositoryCoordinates repository, String commitSha) {
        SourceRepositoryClient client = clients.forRepository(repository);
        var target = pinnedCommit(client, repository, commitSha);
        var paths = client.listFiles(repository, target.sha());
        var snapshot = SourceRepositorySnapshot.streamed(target, paths,
                path -> client.readFile(repository, path, target.sha()));
        if (snapshot.paths().size() != paths.size()) {
            throw new SourceClientException(SourceFailureType.MALFORMED_RESPONSE,
                    "Pinned tree contains repeated file paths");
        }
        return snapshot;
    }

    private static SourceCommit pinnedCommit(
            SourceRepositoryClient client, RepositoryCoordinates repository, String commitSha) {
        var target = client.getCommit(repository, commitSha);
        if (!target.sha().equalsIgnoreCase(commitSha)) {
            throw new SourceClientException(SourceFailureType.MALFORMED_RESPONSE,
                    "Unexpected commit in pinned source response");
        }
        return target;
    }
}
