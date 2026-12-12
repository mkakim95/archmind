package kz.kazdream.archmind.indexing.application;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import kz.kazdream.archmind.indexing.application.port.out.FileAnalyzer;
import kz.kazdream.archmind.indexing.domain.analysis.FileAnalysisResult;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.indexing.domain.analysis.SemanticChunkCandidate;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** Baseline source chunking installed before the architecture analyzers. */
@Component
@Order(0)
public final class SourceTextFileAnalyzer implements FileAnalyzer {

    static final String VERSION = "2.0.0";
    private static final Pattern CREDENTIAL = Pattern.compile(
            "(?i)-----BEGIN [A-Z ]*PRIVATE KEY-----|://[^/\\s:@]+:[^/\\s@]+@"
            + "|(?:password|passwd|secret|token|api[_-]?key|access[_-]?key|authorization|credential)"
            + "[\"']?\\s*[:=]\\s*[^\\s,}]+");
    private static final int LINES_PER_CHUNK = 120;
    private static final int OVERLAP_LINES = 20;

    @Override
    public String name() {
        return "source-text";
    }

    @Override
    public String version() {
        return VERSION;
    }

    @Override
    public boolean contributesArchitectureFacts() {
        return false;
    }

    @Override
    public boolean supports(IndexingFileInput file) {
        return true;
    }

    @Override
    public FileAnalysisResult analyze(IndexingFileInput file) {
        if (file.content().isBlank() || configurationLike(file.path()) || CREDENTIAL.matcher(file.content()).find()) {
            return FileAnalysisResult.empty();
        }
        String[] lines = file.content().split("\\R", -1);
        List<SemanticChunkCandidate> chunks = new ArrayList<>();
        int ordinal = 0;
        for (int offset = 0; offset < lines.length; offset += LINES_PER_CHUNK - OVERLAP_LINES) {
            int exclusiveEnd = Math.min(offset + LINES_PER_CHUNK, lines.length);
            String content = String.join("\n", java.util.Arrays.copyOfRange(lines, offset, exclusiveEnd));
            if (content.isBlank()) {
                continue;
            }
            chunks.add(new SemanticChunkCandidate(
                    "source:" + AnalyzerPipeline.sha256(file.path() + ":" + ordinal),
                    ordinal,
                    offset + 1,
                    exclusiveEnd,
                    content,
                    content,
                    AnalyzerPipeline.sha256(content),
                    name(),
                    VERSION,
                    VERSION));
            ordinal++;
        }
        return new FileAnalysisResult(List.of(), List.of(), chunks);
    }

    private static boolean configurationLike(String path) {
        String normalized = path.toLowerCase(java.util.Locale.ROOT);
        return normalized.endsWith(".yml")
                || normalized.endsWith(".yaml")
                || normalized.endsWith(".properties")
                || normalized.endsWith(".toml")
                || normalized.endsWith(".ini")
                || normalized.endsWith(".conf")
                || normalized.endsWith(".env")
                || normalized.startsWith(".env.")
                || normalized.contains("/.env.");
    }
}
