package kz.kazdream.archmind.source.application;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import kz.kazdream.archmind.source.application.port.out.RepositoryDiscoveryClient;
import kz.kazdream.archmind.source.application.port.out.SourceClientException;
import kz.kazdream.archmind.source.application.port.out.SourceFailureType;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.springframework.stereotype.Component;

@Component
public class RepositoryDiscoveryClients {
    private final Map<SourceProvider, RepositoryDiscoveryClient> clients = new EnumMap<>(SourceProvider.class);

    public RepositoryDiscoveryClients(List<RepositoryDiscoveryClient> clients) {
        for (var client : clients) {
            if (this.clients.put(client.provider(), client) != null) {
                throw new IllegalStateException("Duplicate discovery client for " + client.provider());
            }
        }
    }

    public RepositoryDiscoveryClient forProvider(SourceProvider provider) {
        var client = clients.get(provider);
        if (client == null) {
            throw new SourceClientException(SourceFailureType.PROVIDER_UNAVAILABLE,
                    "Repository discovery is unavailable for " + provider);
        }
        return client;
    }
}
