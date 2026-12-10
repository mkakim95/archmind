package kz.kazdream.archmind.source.application;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import kz.kazdream.archmind.source.application.port.in.SourceLinkPort;
import kz.kazdream.archmind.source.application.port.out.SourceLinkBuilder;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.springframework.stereotype.Service;

@Service
public class SourceLinkService implements SourceLinkPort {

    private final Map<SourceProvider, SourceLinkBuilder> builders =
            new EnumMap<>(SourceProvider.class);

    public SourceLinkService(List<SourceLinkBuilder> builders) {
        for (SourceLinkBuilder builder : builders) {
            SourceLinkBuilder previous = this.builders.put(builder.provider(), builder);
            if (previous != null) {
                throw new IllegalStateException(
                        "more than one source link builder is configured for " + builder.provider());
            }
        }
    }

    @Override
    public String create(
            SourceProvider provider,
            String repositoryUrl,
            String commitSha,
            String path,
            Integer startLine,
            Integer endLine) {
        return builder(provider).create(repositoryUrl, commitSha, path, startLine, endLine);
    }

    @Override
    public String commit(SourceProvider provider, String repositoryUrl, String commitSha) {
        return builder(provider).commit(repositoryUrl, commitSha);
    }

    private SourceLinkBuilder builder(SourceProvider provider) {
        if (provider == null) {
            throw new IllegalArgumentException("provider must not be null");
        }
        SourceLinkBuilder builder = builders.get(provider);
        if (builder == null) {
            throw new IllegalArgumentException(
                    "no source link builder is configured for " + provider.displayName());
        }
        return builder;
    }
}
