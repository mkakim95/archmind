package kz.kazdream.archmind.indexing.application;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import kz.kazdream.archmind.indexing.infrastructure.IndexingProperties;
import org.springframework.util.AntPathMatcher;

/**
 * Decides which files of a commit reach the analyzers at all.
 *
 * <p>Every analyzer supports the files it recognizes and the baseline chunker supports everything
 * else, so without a rule in front of them a repository contributes its lock files, minified
 * bundles, build output, vendored dependencies, generated sources, and binary assets to the index.
 * That is paid for twice: once in embedding cost, and again in retrieval quality, because such
 * chunks crowd real source out of a top-k semantic search.
 *
 * <p>The rules are configuration, not knowledge about a particular repository. Path rules are
 * applied to the listing of a commit before content is read, so an excluded file is never
 * downloaded; the size rule needs the text and is applied before analysis.
 */
final class IndexingFileFilter {

    /** Ant patterns are '/'-separated, which is also how a repository path is spelled. */
    private static final AntPathMatcher MATCHER = new AntPathMatcher();

    private final List<String> pathPatterns;
    private final Set<String> extensions;
    private final long maxCharacters;

    private IndexingFileFilter(List<String> pathPatterns, Set<String> extensions, long maxCharacters) {
        this.pathPatterns = pathPatterns;
        this.extensions = extensions;
        this.maxCharacters = maxCharacters;
    }

    static IndexingFileFilter from(IndexingProperties.Exclusions exclusions) {
        Set<String> extensions = new LinkedHashSet<>();
        for (String extension : exclusions.extensions()) {
            String normalized = extension.strip().toLowerCase(Locale.ROOT);
            if (normalized.isEmpty()) {
                continue;
            }
            extensions.add(normalized.startsWith(".") ? normalized : "." + normalized);
        }
        List<String> patterns = exclusions.pathPatterns().stream()
                .map(String::strip)
                .filter(pattern -> !pattern.isEmpty())
                .toList();
        return new IndexingFileFilter(
                patterns,
                extensions,
                exclusions.limitsFileSize() ? exclusions.maxFileSize().toBytes() : 0);
    }

    /** Whether a path may be read from the provider and indexed. */
    boolean accepts(String path) {
        String normalized = path.toLowerCase(Locale.ROOT);
        for (String extension : extensions) {
            if (normalized.endsWith(extension)) {
                return false;
            }
        }
        for (String pattern : pathPatterns) {
            if (MATCHER.match(pattern, path)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Whether an already read file is small enough to index.
     *
     * <p>A UTF-8 encoding is never shorter than the character count it decodes to, so a text that
     * already has more characters than the configured byte limit cannot fit within it. Comparing
     * characters keeps the check free of a re-encoding pass over every file in the repository.
     */
    boolean acceptsSize(String content) {
        return maxCharacters == 0 || content.length() <= maxCharacters;
    }
}
