package kz.kazdream.archmind.source.domain;

public record SourceBranch(String name, String headCommitSha) {

    public SourceBranch {
        name = SourceValues.branch(name);
        headCommitSha = SourceValues.commitSha(headCommitSha, false, "headCommitSha");
    }
}
