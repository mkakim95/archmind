package kz.kazdream.archmind.source.application;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import kz.kazdream.archmind.source.application.port.out.SourceClientException;
import kz.kazdream.archmind.source.application.port.out.SourceFailureType;
import kz.kazdream.archmind.source.application.port.out.SourceRepositoryClient;
import kz.kazdream.archmind.source.domain.RepositoryCoordinates;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.springframework.stereotype.Component;

/** Selects the read adapter that owns a repository's hosting provider. */
@Component
public class SourceRepositoryClients {

    private final Map<SourceProvider, SourceRepositoryClient> clients =
            new EnumMap<>(SourceProvider.class);

    public SourceRepositoryClients(List<SourceRepositoryClient> clients) {
        for (SourceRepositoryClient client : clients) {
            SourceRepositoryClient previous = this.clients.put(client.provider(), client);
            if (previous != null) {
                throw new IllegalStateException(
                        "more than one source client is configured for " + client.provider());
            }
        }
    }

    public SourceRepositoryClient forProvider(SourceProvider provider) {
        SourceRepositoryClient client = clients.get(provider);
        if (client == null) {
            throw new SourceClientException(
                    SourceFailureType.PROVIDER_UNAVAILABLE,
                    provider.displayName() + " access is not configured");
        }
        return client;
    }

    public SourceRepositoryClient forRepository(RepositoryCoordinates repository) {
        return forProvider(repository.provider());
    }
}
