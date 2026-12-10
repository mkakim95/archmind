package kz.kazdream.archmind.source.application.port.in;

import kz.kazdream.archmind.source.domain.SourceProvider;

public interface SourceLinkPort {

    String commit(SourceProvider provider, String repositoryUrl, String commitSha);

    String create(
            SourceProvider provider,
            String repositoryUrl,
            String commitSha,
            String path,
            Integer startLine,
            Integer endLine);
}
