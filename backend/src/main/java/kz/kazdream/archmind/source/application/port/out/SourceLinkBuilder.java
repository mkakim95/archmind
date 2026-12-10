package kz.kazdream.archmind.source.application.port.out;

import kz.kazdream.archmind.source.domain.SourceProvider;

/** Provider-specific syntax for immutable, commit-pinned web links to source. */
public interface SourceLinkBuilder {

    SourceProvider provider();

    String commit(String repositoryUrl, String commitSha);

    String create(
            String repositoryUrl,
            String commitSha,
            String path,
            Integer startLine,
            Integer endLine);
}
