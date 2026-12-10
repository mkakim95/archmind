package kz.kazdream.archmind.source.domain;

public record SourceProject(
        long id,
        String webUrl,
        String httpRepositoryUrl,
        String sshRepositoryUrl) {

    public SourceProject {
        if (id <= 0) {
            throw new IllegalArgumentException("id must be greater than zero");
        }
        webUrl = SourceValues.required(webUrl, "webUrl");
        httpRepositoryUrl = SourceValues.required(httpRepositoryUrl, "httpRepositoryUrl");
        sshRepositoryUrl = SourceValues.required(sshRepositoryUrl, "sshRepositoryUrl");
    }
}
