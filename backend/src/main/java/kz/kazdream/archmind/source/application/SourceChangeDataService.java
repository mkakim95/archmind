package kz.kazdream.archmind.source.application;

import java.util.ArrayList;
import java.util.List;
import kz.kazdream.archmind.source.application.port.in.SourceChangeDataPort;
import kz.kazdream.archmind.source.application.port.in.SourceSnapshotDataPort;
import kz.kazdream.archmind.source.application.port.out.SourceRepositoryClient;
import kz.kazdream.archmind.source.domain.RepositoryCoordinates;
import kz.kazdream.archmind.source.domain.SourceChangeEvent;
import kz.kazdream.archmind.source.domain.SourceChangeSet;
import kz.kazdream.archmind.source.domain.SourceChangedFileContent;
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
        var targetCommit = client.getCommit(repository, event.afterSha());
        var changes = client.compare(repository, event.beforeSha(), event.afterSha());
        List<SourceChangedFileContent> files = new ArrayList<>(changes.size());
        for (var change : changes) {
            String content = change.requiresTargetContent()
                    ? client.readFile(repository, change.newPath(), event.afterSha())
                    : null;
            files.add(new SourceChangedFileContent(change, content));
        }
        return new SourceChangeSet(event, targetCommit, files);
    }

    @Override
    public SourceRepositorySnapshot load(RepositoryCoordinates repository, String commitSha) {
        SourceRepositoryClient client = clients.forRepository(repository);
        var targetCommit = client.getCommit(repository, commitSha);
        return SourceRepositorySnapshot.streamed(
                targetCommit,
                client.listFiles(repository, commitSha),
                path -> client.readFile(repository, path, commitSha));
    }
}
