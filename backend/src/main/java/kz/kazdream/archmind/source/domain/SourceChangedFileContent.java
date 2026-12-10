package kz.kazdream.archmind.source.domain;

import java.util.Objects;

public record SourceChangedFileContent(SourceFileChange change, String content) {

    public SourceChangedFileContent {
        Objects.requireNonNull(change, "change must not be null");
        if (change.requiresTargetContent() && content == null) {
            throw new IllegalArgumentException("target content is required for " + change.type());
        }
        if (!change.requiresTargetContent() && content != null) {
            throw new IllegalArgumentException("deleted files must not carry target content");
        }
    }
}
