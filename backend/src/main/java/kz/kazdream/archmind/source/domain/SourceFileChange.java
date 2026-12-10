package kz.kazdream.archmind.source.domain;

import java.util.Objects;

public record SourceFileChange(SourceChangeType type, String oldPath, String newPath) {

    public SourceFileChange {
        Objects.requireNonNull(type, "type must not be null");
        oldPath = SourceValues.repositoryPath(oldPath, "oldPath");
        newPath = SourceValues.repositoryPath(newPath, "newPath");
        if (type == SourceChangeType.ADDED && !oldPath.equals(newPath)) {
            throw new IllegalArgumentException("added files must use the same old and new path");
        }
        if (type == SourceChangeType.DELETED && !oldPath.equals(newPath)) {
            throw new IllegalArgumentException("deleted files must use the same old and new path");
        }
        if (type == SourceChangeType.RENAMED && oldPath.equals(newPath)) {
            throw new IllegalArgumentException("renamed files must retain distinct old and new paths");
        }
    }

    public boolean requiresTargetContent() {
        return type != SourceChangeType.DELETED;
    }
}
