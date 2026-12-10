package kz.kazdream.archmind.analysis.java;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import kz.kazdream.archmind.indexing.application.port.out.RepositoryTechnologyDetector;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.indexing.domain.technology.FileTechnologyDetection;
import kz.kazdream.archmind.indexing.domain.technology.TechnologyCandidate;
import kz.kazdream.archmind.indexing.domain.technology.TechnologyCategory;
import kz.kazdream.archmind.indexing.domain.technology.TechnologyDetectionSignal;
import org.springframework.stereotype.Component;

/**
 * Extension-based source-language detector.
 *
 * <p>The extension catalog belongs to this replaceable adapter rather than the
 * generic indexing model. It intentionally reports one file-level signal and
 * leaves repository dominance to the generic aggregator.
 */
@Component
public final class SourceLanguageTechnologyDetector implements RepositoryTechnologyDetector {

    static final String DETECTOR_NAME = "source-language-extension";
    static final String VERSION = "1.0.0";
    private static final long MAX_WEIGHT = 1_000_000_000L;
    private static final Map<String, TechnologyCandidate> CANDIDATES = Map.ofEntries(
            language(".java", "Java"),
            language(".kt", "Kotlin"),
            language(".kts", "Kotlin"),
            language(".ts", "TypeScript"),
            language(".tsx", "TypeScript"),
            language(".mts", "TypeScript"),
            language(".cts", "TypeScript"),
            language(".js", "JavaScript"),
            language(".jsx", "JavaScript"),
            language(".mjs", "JavaScript"),
            language(".cjs", "JavaScript"),
            language(".py", "Python"),
            language(".pyw", "Python"),
            language(".go", "Go"),
            language(".rs", "Rust"),
            language(".cs", "C#"),
            language(".c", "C"),
            language(".cc", "C++"),
            language(".cpp", "C++"),
            language(".cxx", "C++"),
            language(".hh", "C++"),
            language(".hpp", "C++"),
            language(".hxx", "C++"),
            language(".rb", "Ruby"),
            language(".php", "PHP"),
            language(".swift", "Swift"),
            language(".scala", "Scala"),
            language(".sc", "Scala"));

    @Override
    public String name() {
        return DETECTOR_NAME;
    }

    @Override
    public String version() {
        return VERSION;
    }

    @Override
    public boolean supports(IndexingFileInput file) {
        String path = file.path().toLowerCase(Locale.ROOT);
        return candidate(path) != null && !TechnologyDetectionSupport.excludedPath(path);
    }

    @Override
    public FileTechnologyDetection detect(IndexingFileInput file) {
        if (!supports(file)) {
            return FileTechnologyDetection.empty(file.path());
        }
        long utf8Bytes = file.content().getBytes(StandardCharsets.UTF_8).length;
        if (utf8Bytes == 0) {
            return FileTechnologyDetection.empty(file.path());
        }
        TechnologyDetectionSignal signal = new TechnologyDetectionSignal(
                candidate(file.path().toLowerCase(Locale.ROOT)),
                1.0,
                Math.min(utf8Bytes, MAX_WEIGHT),
                null,
                DETECTOR_NAME,
                VERSION);
        return new FileTechnologyDetection(file.path(), List.of(signal));
    }

    private static TechnologyCandidate candidate(String lowerCasePath) {
        if (lowerCasePath.endsWith(".gradle.kts")) {
            return null;
        }
        int extensionStart = lowerCasePath.lastIndexOf('.');
        return extensionStart < 0
                ? null
                : CANDIDATES.get(lowerCasePath.substring(extensionStart));
    }

    private static Map.Entry<String, TechnologyCandidate> language(
            String extension,
            String displayName) {
        return Map.entry(
                extension,
                new TechnologyCandidate(
                        TechnologyCategory.LANGUAGE, displayName, null));
    }
}
