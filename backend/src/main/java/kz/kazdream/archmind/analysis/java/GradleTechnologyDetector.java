package kz.kazdream.archmind.analysis.java;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import kz.kazdream.archmind.indexing.application.port.out.RepositoryTechnologyDetector;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.indexing.domain.technology.FileTechnologyDetection;
import kz.kazdream.archmind.indexing.domain.technology.TechnologyCandidate;
import kz.kazdream.archmind.indexing.domain.technology.TechnologyCategory;
import kz.kazdream.archmind.indexing.domain.technology.TechnologyDetectionSignal;
import org.springframework.stereotype.Component;

/**
 * Inert Gradle script detector. Scripts are treated as text and are never
 * executed.
 */
@Component
public final class GradleTechnologyDetector implements RepositoryTechnologyDetector {

    static final String DETECTOR_NAME = "gradle-technology";
    static final String VERSION = "1.0.0";
    private static final int MAX_MANIFEST_CHARACTERS = 2_000_000;
    private static final String QUOTE = "[\"']";
    private static final String STATEMENT_BOUNDARY = "(?:^|[;{}])";
    private static final Pattern BOOT_PLUGIN = Pattern.compile(
            "(?m)" + STATEMENT_BOUNDARY + "[\\t ]*id[\\t ]*(?:\\([\\t ]*" + QUOTE
                    + "org\\.springframework\\.boot" + QUOTE + "[\\t ]*\\)|[\\t ]+"
                    + QUOTE + "org\\.springframework\\.boot" + QUOTE + ")"
                    + "(?:[\\t ]*(?:\\R[\\t ]*)?version[\\t ]*(?:\\([\\t ]*)?"
                    + "(?:" + QUOTE + "([^\"']+)" + QUOTE
                    + "|([^\\s})]+))[\\t ]*\\)?)?");
    private static final Pattern APPLY_BOOT_PLUGIN = Pattern.compile(
            "(?m)" + STATEMENT_BOUNDARY + "[\\t ]*apply[\\t ]*(?:\\([\\t ]*plugin[\\t ]*=[\\t ]*"
                    + QUOTE + "org\\.springframework\\.boot" + QUOTE + "[\\t ]*\\)"
                    + "|plugin[\\t ]*:[\\t ]*" + QUOTE
                    + "org\\.springframework\\.boot" + QUOTE + ")");
    private static final Pattern BOOT_COORDINATE = Pattern.compile(
            "(?m)" + STATEMENT_BOUNDARY
                    + "[\\t ]*(?:classpath|implementation|api|compile|compileOnly|runtimeOnly"
                    + "|annotationProcessor)"
                    + "[\\t ]*(?:\\([\\t ]*)?" + QUOTE
                    + "org\\.springframework\\.boot:"
                    + "(?:spring-boot-gradle-plugin|spring-boot-dependencies"
                    + "|spring-boot(?:-starter(?:-[A-Za-z0-9_.-]+)?)?)"
                    + "(?::([^\"'\\s)]+))?" + QUOTE);
    private static final TechnologyCandidate GRADLE =
            new TechnologyCandidate(TechnologyCategory.BUILD_TOOL, "Gradle", null);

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
        String name = TechnologyDetectionSupport.baseName(file.path()).toLowerCase(Locale.ROOT);
        return (name.equals("build.gradle") || name.equals("build.gradle.kts"))
                && !TechnologyDetectionSupport.excludedPath(file.path());
    }

    @Override
    public FileTechnologyDetection detect(IndexingFileInput file) {
        if (!supports(file)) {
            return FileTechnologyDetection.empty(file.path());
        }
        List<TechnologyDetectionSignal> signals = new ArrayList<>();
        signals.add(signal(GRADLE, 1, 1.0));
        if (file.content().length() > MAX_MANIFEST_CHARACTERS) {
            return new FileTechnologyDetection(file.path(), signals);
        }

        String script = withoutComments(file.content());
        List<BootDeclaration> declarations = declarations(script);
        if (!declarations.isEmpty()) {
            Set<String> versions = new LinkedHashSet<>();
            boolean unresolvedExplicitVersion = false;
            for (BootDeclaration declaration : declarations) {
                if (declaration.rawVersion() == null) {
                    continue;
                }
                Optional<String> version =
                        TechnologyDetectionSupport.exactVersion(declaration.rawVersion());
                if (version.isPresent()) {
                    versions.add(version.get());
                } else {
                    unresolvedExplicitVersion = true;
                }
            }
            String version = versions.size() == 1 && !unresolvedExplicitVersion
                    ? versions.iterator().next()
                    : null;
            int sourceLine = declarations.stream()
                    .mapToInt(BootDeclaration::sourceLine)
                    .min()
                    .orElse(1);
            signals.add(signal(
                    new TechnologyCandidate(
                            TechnologyCategory.FRAMEWORK, "Spring Boot", version),
                    sourceLine,
                    1.0));
        }
        return new FileTechnologyDetection(file.path(), signals);
    }

    private TechnologyDetectionSignal signal(
            TechnologyCandidate candidate,
            int sourceLine,
            double confidence) {
        return new TechnologyDetectionSignal(
                candidate,
                confidence,
                1,
                sourceLine,
                DETECTOR_NAME,
                VERSION);
    }

    private static List<BootDeclaration> declarations(String script) {
        List<BootDeclaration> declarations = new ArrayList<>();
        Matcher plugin = BOOT_PLUGIN.matcher(script);
        while (plugin.find()) {
            declarations.add(new BootDeclaration(
                    plugin.group(1) == null ? plugin.group(2) : plugin.group(1),
                    TechnologyDetectionSupport.lineAt(script, plugin.start())));
        }
        Matcher applied = APPLY_BOOT_PLUGIN.matcher(script);
        while (applied.find()) {
            declarations.add(new BootDeclaration(
                    null,
                    TechnologyDetectionSupport.lineAt(script, applied.start())));
        }
        Matcher coordinate = BOOT_COORDINATE.matcher(script);
        while (coordinate.find()) {
            declarations.add(new BootDeclaration(
                    coordinate.group(1),
                    TechnologyDetectionSupport.lineAt(script, coordinate.start())));
        }
        return List.copyOf(declarations);
    }

    /**
     * Replaces comments with spaces while preserving newlines and quoted text,
     * so evidence lines remain stable and commented-out plugins are ignored.
     */
    private static String withoutComments(String source) {
        StringBuilder result = new StringBuilder(source.length());
        LexicalState state = LexicalState.CODE;
        boolean escaped = false;
        for (int index = 0; index < source.length(); index++) {
            char current = source.charAt(index);
            char next = index + 1 < source.length() ? source.charAt(index + 1) : '\0';
            char afterNext = index + 2 < source.length() ? source.charAt(index + 2) : '\0';
            switch (state) {
                case CODE -> {
                    if (current == '/' && next == '/') {
                        result.append("  ");
                        index++;
                        state = LexicalState.LINE_COMMENT;
                    } else if (current == '/' && next == '*') {
                        result.append("  ");
                        index++;
                        state = LexicalState.BLOCK_COMMENT;
                    } else if (current == '\'' && next == '\'' && afterNext == '\'') {
                        result.append("   ");
                        index += 2;
                        state = LexicalState.TRIPLE_SINGLE_QUOTE;
                    } else if (current == '"' && next == '"' && afterNext == '"') {
                        result.append("   ");
                        index += 2;
                        state = LexicalState.TRIPLE_DOUBLE_QUOTE;
                    } else {
                        result.append(current);
                        if (current == '\'') {
                            state = LexicalState.SINGLE_QUOTE;
                            escaped = false;
                        } else if (current == '"') {
                            state = LexicalState.DOUBLE_QUOTE;
                            escaped = false;
                        }
                    }
                }
                case LINE_COMMENT -> {
                    if (current == '\n') {
                        result.append('\n');
                        state = LexicalState.CODE;
                    } else {
                        result.append(' ');
                    }
                }
                case BLOCK_COMMENT -> {
                    if (current == '*' && next == '/') {
                        result.append("  ");
                        index++;
                        state = LexicalState.CODE;
                    } else {
                        result.append(current == '\n' ? '\n' : ' ');
                    }
                }
                case SINGLE_QUOTE -> {
                    result.append(current);
                    if (current == '\'' && !escaped) {
                        state = LexicalState.CODE;
                    }
                    escaped = current == '\\' && !escaped;
                    if (current != '\\') {
                        escaped = false;
                    }
                }
                case DOUBLE_QUOTE -> {
                    result.append(current);
                    if (current == '"' && !escaped) {
                        state = LexicalState.CODE;
                    }
                    escaped = current == '\\' && !escaped;
                    if (current != '\\') {
                        escaped = false;
                    }
                }
                case TRIPLE_SINGLE_QUOTE -> {
                    if (current == '\'' && next == '\'' && afterNext == '\'') {
                        result.append("   ");
                        index += 2;
                        state = LexicalState.CODE;
                    } else {
                        result.append(current == '\n' ? '\n' : ' ');
                    }
                }
                case TRIPLE_DOUBLE_QUOTE -> {
                    if (current == '"' && next == '"' && afterNext == '"') {
                        result.append("   ");
                        index += 2;
                        state = LexicalState.CODE;
                    } else {
                        result.append(current == '\n' ? '\n' : ' ');
                    }
                }
            }
        }
        return result.toString();
    }

    private enum LexicalState {
        CODE,
        LINE_COMMENT,
        BLOCK_COMMENT,
        SINGLE_QUOTE,
        DOUBLE_QUOTE,
        TRIPLE_SINGLE_QUOTE,
        TRIPLE_DOUBLE_QUOTE
    }

    private record BootDeclaration(String rawVersion, int sourceLine) {}
}
