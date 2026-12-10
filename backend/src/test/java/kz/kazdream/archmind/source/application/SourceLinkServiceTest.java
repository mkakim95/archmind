package kz.kazdream.archmind.source.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import kz.kazdream.archmind.source.domain.SourceProvider;
import kz.kazdream.archmind.source.infrastructure.gitea.GiteaSourceLinkBuilder;
import kz.kazdream.archmind.source.infrastructure.github.GitHubSourceLinkBuilder;
import kz.kazdream.archmind.source.infrastructure.gitlab.GitLabSourceLinkBuilder;
import org.junit.jupiter.api.Test;

class SourceLinkServiceTest {

    private final SourceLinkService links = new SourceLinkService(
            List.of(
                    new GitLabSourceLinkBuilder(),
                    new GitHubSourceLinkBuilder(),
                    new GiteaSourceLinkBuilder()));

    @Test
    void linksIndexedServicesToTheExactRevisionWithoutInventingAFile() {
        String sha = "a".repeat(40);
        String remote = "https://forge.example/team/source-service.git";
        for (SourceProvider provider : SourceProvider.values()) {
            String path = provider == SourceProvider.GITLAB ? "/-/commit/" : "/commit/";
            assertThat(links.commit(provider, remote, sha))
                    .isEqualTo("https://forge.example/team/source-service" + path + sha);
        }
    }

    @Test
    void createsCommitPinnedLinksWithEncodedPathsAndLineRanges() {
        String sha = "a".repeat(40);

        assertThat(links.create(
                        SourceProvider.GITLAB,
                        "https://gitlab.example.com/team/orders.git",
                        sha,
                        "src/main/java/Order Handler.java",
                        12,
                        18))
                .isEqualTo("https://gitlab.example.com/team/orders/-/blob/" + sha
                        + "/src/main/java/Order%20Handler.java#L12-18");
        assertThat(links.create(
                        SourceProvider.GITLAB,
                        "git@gitlab.example.com:team/orders.git",
                        sha,
                        "README.md",
                        4,
                        null))
                .isEqualTo("https://gitlab.example.com/team/orders/-/blob/" + sha
                        + "/README.md#L4");
    }

    @Test
    void usesTheGitHubBlobAndLineAnchorSyntaxForGitHubRepositories() {
        String sha = "a".repeat(40);

        assertThat(links.create(
                        SourceProvider.GITHUB,
                        "https://github.com/acme/orders.git",
                        sha,
                        "src/main/java/Order Handler.java",
                        12,
                        18))
                .isEqualTo("https://github.com/acme/orders/blob/" + sha
                        + "/src/main/java/Order%20Handler.java#L12-L18");
        assertThat(links.create(
                        SourceProvider.GITHUB,
                        "git@github.com:acme/orders.git",
                        sha,
                        "README.md",
                        4,
                        null))
                .isEqualTo("https://github.com/acme/orders/blob/" + sha + "/README.md#L4");
    }

    @Test
    void usesTheGiteaSrcCommitAndLineAnchorSyntaxForGiteaRepositories() {
        String sha = "a".repeat(40);

        assertThat(links.create(
                        SourceProvider.GITEA,
                        "https://gitea.example.com/acme/orders.git",
                        sha,
                        "src/main/java/Order Handler.java",
                        12,
                        18))
                .isEqualTo("https://gitea.example.com/acme/orders/src/commit/" + sha
                        + "/src/main/java/Order%20Handler.java#L12-L18");
        assertThat(links.create(
                        SourceProvider.GITEA,
                        "git@gitea.example.com:acme/orders.git",
                        sha,
                        "README.md",
                        4,
                        null))
                .isEqualTo("https://gitea.example.com/acme/orders/src/commit/" + sha + "/README.md#L4");
    }

    @Test
    void percentEncodesEveryPathByteThatIsNotAllowedInASegment() {
        String sha = "a".repeat(40);

        assertThat(blob("docs/café.md", sha)).endsWith("/docs/caf%C3%A9.md");
        assertThat(blob("docs/日本.md", sha)).endsWith("/docs/%E6%97%A5%E6%9C%AC.md");
        assertThat(blob("docs/report [draft]#1?.md", sha))
                .endsWith("/docs/report%20%5Bdraft%5D%231%3F.md");
        assertThat(blob("docs/100%.md", sha)).endsWith("/docs/100%25.md");
    }

    @Test
    void keepsPathCharactersThatAreAlreadyValidInASegment() {
        String sha = "a".repeat(40);
        String segment = "a-b_c.d~e!f$g&h'i(j)k*l+m,n;o=p:q@r.md";

        assertThat(blob("docs/" + segment, sha)).endsWith("/docs/" + segment);
    }

    @Test
    void rejectsMutableRefsAndUnsafePaths() {
        assertThatThrownBy(() -> links.create(
                        SourceProvider.GITLAB,
                        "https://gitlab.example.com/team/orders.git",
                        "main",
                        "README.md",
                        null,
                        null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> links.create(
                        SourceProvider.GITHUB,
                        "https://github.com/acme/orders.git",
                        "a".repeat(40),
                        "../secret.txt",
                        null,
                        null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** Same path through all provider adapters, asserting one shared encoding. */
    private String blob(String path, String sha) {
        String gitLab = links.create(
                SourceProvider.GITLAB, "https://gitlab.example.com/team/orders.git", sha, path, null, null);
        String gitHub = links.create(
                SourceProvider.GITHUB, "https://github.com/acme/orders.git", sha, path, null, null);
        String gitea = links.create(
                SourceProvider.GITEA, "https://gitea.example.com/acme/orders.git", sha, path, null, null);
        assertThat(gitLab).startsWith("https://gitlab.example.com/team/orders/-/blob/" + sha + "/");
        assertThat(gitHub).startsWith("https://github.com/acme/orders/blob/" + sha + "/");
        assertThat(gitea).startsWith("https://gitea.example.com/acme/orders/src/commit/" + sha + "/");
        String gitHubTail = gitHub.substring(gitHub.indexOf("/blob/") + "/blob/".length() + sha.length());
        assertThat(gitHubTail)
                .isEqualTo(gitLab.substring(gitLab.indexOf("/-/blob/") + "/-/blob/".length() + sha.length()));
        assertThat(gitHubTail)
                .isEqualTo(gitea.substring(gitea.indexOf("/src/commit/") + "/src/commit/".length() + sha.length()));
        return gitHub;
    }
}
