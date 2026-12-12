package kz.kazdream.archmind.indexing.application;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import kz.kazdream.archmind.indexing.application.port.out.SourceScopeClassifier;
import kz.kazdream.archmind.indexing.application.port.out.SourceScopeClassifier.SourceRole;
import kz.kazdream.archmind.indexing.domain.analysis.ContentDigest;
import kz.kazdream.archmind.indexing.infrastructure.IndexingProperties;
import kz.kazdream.archmind.indexing.infrastructure.IndexingProperties.ScopeOverride;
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

    private final List<ScopeOverride> overrides;
    private final List<SourceScopeClassifier> classifiers;
    private final String signature;

    private IndexingFileFilter(List<String> pathPatterns, Set<String> extensions, long maxCharacters,
            List<ScopeOverride> overrides, List<SourceScopeClassifier> classifiers) {
        this.overrides = overrides;
        this.classifiers = List.copyOf(classifiers);
        var policy = new StringBuilder("scope:1;limit=").append(maxCharacters);
        pathPatterns.stream().sorted().forEach(pattern -> append(policy, "path", pattern));
        extensions.stream().sorted().forEach(extension -> append(policy, "ext", extension));
        overrides.forEach(rule -> append(policy, rule.role().name(), rule.pattern()));
        classifiers.forEach(classifier -> append(policy, "adapter", classifier.policyVersion()));
        this.signature = ContentDigest.sha256(policy.toString());
        this.pathPatterns = pathPatterns;
        this.extensions = extensions;
        this.maxCharacters = maxCharacters;
    }

    static IndexingFileFilter from(IndexingProperties.Exclusions exclusions) {
        return from(exclusions, List.of());
    }

    static IndexingFileFilter from(
            IndexingProperties.Exclusions exclusions, List<SourceScopeClassifier> classifiers) {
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
                exclusions.limitsFileSize() ? exclusions.maxFileSize().toBytes() : 0,
                exclusions.scopeOverrides(),
                classifiers);
    }

    private static void append(StringBuilder policy, String tag, String value) {
        policy.append(';').append(tag).append(':').append(value.length()).append(':').append(value);
    }

    String signature() {
        return signature;
    }

    SourceRole role(String path) {
        for (var override : overrides) {
            if (MATCHER.match(override.pattern(), path)) {
                return override.role();
            }
        }
        SourceRole result = SourceRole.UNKNOWN;
        for (var classifier : classifiers) {
            SourceRole role = classifier.classify(path);
            if (role == SourceRole.PRODUCTION) {
                result = role;
            } else if (role != SourceRole.UNKNOWN) {
                return role;
            }
        }
        return result;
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
        return switch (role(path)) {
            case PRODUCTION, UNKNOWN -> true;
            case TEST, GENERATED, EXAMPLE -> false;
        };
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
