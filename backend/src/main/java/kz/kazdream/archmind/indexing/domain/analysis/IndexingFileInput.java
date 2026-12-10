package kz.kazdream.archmind.indexing.domain.analysis;

import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * One repository file as it is handed to the analyzers, with the facts derived from its content.
 *
 * <p>A file is asked the same questions several times on its way through indexing: analyzer
 * selection and detector selection both ask whether it is binary, the unchanged-file check and the
 * stored row both need its digest. Each answer is computed once per instance and kept, so a full
 * index walks a file's characters a fixed number of times rather than once per question. The
 * answers are derived from immutable content, so a race can only repeat work, never change it.
 */
public final class IndexingFileInput {

    private static final Pattern TRAVERSING_PATH = Pattern.compile("(^|.*/)\\.\\.(/.*|$)");
    private static final Pattern COMMIT_SHA = Pattern.compile("[0-9a-f]{40}([0-9a-f]{24})?");

    private final UUID serviceId;
    private final UUID repositoryId;
    private final String branch;
    private final String path;
    private final String commitSha;
    private final String content;

    private Boolean binary;
    private String contentHash;
    private int byteSize = -1;

    public IndexingFileInput(
            UUID serviceId,
            UUID repositoryId,
            String branch,
            String path,
            String commitSha,
            String content) {
        Objects.requireNonNull(serviceId, "serviceId");
        Objects.requireNonNull(repositoryId, "repositoryId");
        if (branch == null || branch.isBlank()) {
            throw new IllegalArgumentException("branch must not be blank");
        }
        if (path == null || path.isBlank() || path.startsWith("/")
                || TRAVERSING_PATH.matcher(path).matches()) {
            throw new IllegalArgumentException("path must be repository-relative");
        }
        if (commitSha == null || !COMMIT_SHA.matcher(commitSha).matches()) {
            throw new IllegalArgumentException("commitSha must be a lowercase Git SHA");
        }
        Objects.requireNonNull(content, "content");
        this.serviceId = serviceId;
        this.repositoryId = repositoryId;
        this.branch = branch;
        this.path = path;
        this.commitSha = commitSha;
        this.content = content;
    }

    public UUID serviceId() {
        return serviceId;
    }

    public UUID repositoryId() {
        return repositoryId;
    }

    public String branch() {
        return branch;
    }

    public String path() {
        return path;
    }

    public String commitSha() {
        return commitSha;
    }

    public String content() {
        return content;
    }

    /**
     * Reports whether the file was read as binary. A NUL byte never occurs in source text, so it is
     * the same cheap heuristic Git uses to separate binary blobs from text. Analyzers parse source
     * text only, so binary content is dropped at the input boundary rather than guessed at.
     */
    public boolean isBinary() {
        Boolean known = binary;
        if (known == null) {
            known = content.indexOf('\0') >= 0;
            binary = known;
        }
        return known;
    }

    /** The digest identifying this content, used to recognize a file that has not changed. */
    public String contentHash() {
        String known = contentHash;
        if (known == null) {
            known = ContentDigest.sha256(content);
            contentHash = known;
        }
        return known;
    }

    /**
     * The size of the content in UTF-8 bytes.
     *
     * <p>Counted rather than measured on an encoded copy: the copy would be a second full-size
     * allocation of every indexed file, thrown away after reading one number off it.
     */
    public int byteSize() {
        int known = byteSize;
        if (known < 0) {
            known = utf8Length(content);
            byteSize = known;
        }
        return known;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof IndexingFileInput file
                && serviceId.equals(file.serviceId)
                && repositoryId.equals(file.repositoryId)
                && branch.equals(file.branch)
                && path.equals(file.path)
                && commitSha.equals(file.commitSha)
                && content.equals(file.content);
    }

    @Override
    public int hashCode() {
        return Objects.hash(serviceId, repositoryId, branch, path, commitSha, content);
    }

    /** Identifies the file without reproducing its content, which is never safe to log. */
    @Override
    public String toString() {
        return "IndexingFileInput[repositoryId=" + repositoryId
                + ", branch=" + branch
                + ", path=" + path
                + ", commitSha=" + commitSha
                + ", characters=" + content.length() + "]";
    }

    /**
     * Counts what {@code content.getBytes(UTF_8).length} would report, including the single
     * replacement byte the encoder substitutes for an unpaired surrogate.
     */
    private static int utf8Length(String content) {
        int length = 0;
        for (int index = 0; index < content.length(); index++) {
            char character = content.charAt(index);
            if (character < 0x80) {
                length += 1;
            } else if (character < 0x800) {
                length += 2;
            } else if (Character.isSurrogate(character)) {
                if (Character.isHighSurrogate(character)
                        && index + 1 < content.length()
                        && Character.isLowSurrogate(content.charAt(index + 1))) {
                    length += 4;
                    index++;
                } else {
                    length += 1;
                }
            } else {
                length += 3;
            }
        }
        return length;
    }
}
