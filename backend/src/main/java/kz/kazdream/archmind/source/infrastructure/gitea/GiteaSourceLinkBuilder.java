package kz.kazdream.archmind.source.infrastructure.gitea;

import kz.kazdream.archmind.source.application.port.out.SourceLinkBuilder;
import kz.kazdream.archmind.source.domain.SourceLinkFormats;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.springframework.stereotype.Component;

@Component
public class GiteaSourceLinkBuilder implements SourceLinkBuilder {

    @Override
    public SourceProvider provider() {
        return SourceProvider.GITEA;
    }

    @Override
    public String commit(String repositoryUrl, String commitSha) {
        return SourceLinkFormats.webProjectUrl(repositoryUrl) + "/commit/" + SourceLinkFormats.commitSha(commitSha);
    }

    @Override
    public String create(
            String repositoryUrl,
            String commitSha,
            String path,
            Integer startLine,
            Integer endLine) {
        String sha = SourceLinkFormats.commitSha(commitSha);
        String encodedPath = SourceLinkFormats.encodeRepositoryPath(path);
        String projectUrl = SourceLinkFormats.webProjectUrl(repositoryUrl);
        return projectUrl + "/src/commit/" + sha + "/" + encodedPath + lineAnchor(startLine, endLine);
    }

    private static String lineAnchor(Integer startLine, Integer endLine) {
        Integer effectiveEnd = SourceLinkFormats.effectiveEndLine(startLine, endLine);
        if (effectiveEnd == null) {
            return "";
        }
        return effectiveEnd.equals(startLine) ? "#L" + startLine : "#L" + startLine + "-L" + effectiveEnd;
    }
}
