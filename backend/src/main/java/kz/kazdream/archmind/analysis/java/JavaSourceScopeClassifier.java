package kz.kazdream.archmind.analysis.java;

import java.util.regex.Pattern;
import kz.kazdream.archmind.indexing.application.port.out.SourceScopeClassifier;
import org.springframework.stereotype.Component;

/** Maven and Gradle source sets, including module-local resources used as analysis inputs. */
@Component
public final class JavaSourceScopeClassifier implements SourceScopeClassifier {

    private static final Pattern SOURCE_SET = Pattern.compile(
            "(?:^|/)src/(main|test|testFixtures|integrationTest|examples?|generated)/(?:java|resources)/");
    private static final Pattern GENERATED = Pattern.compile(
            "(?:^|/)(?:target/generated-(?:test-)?sources|build/generated)/");
    private static final Pattern EXAMPLE_MODULE = Pattern.compile("(?:^|/)examples?/");

    @Override
    public SourceRole classify(String path) {
        var source = SOURCE_SET.matcher(path);
        if (!source.find()) {
            return path.endsWith(".java") && GENERATED.matcher(path).find()
                    ? SourceRole.GENERATED : SourceRole.UNKNOWN;
        }
        return switch (source.group(1)) {
            case "main" -> EXAMPLE_MODULE.matcher(path).region(0, source.start(1)).find()
                    ? SourceRole.EXAMPLE : SourceRole.PRODUCTION;
            case "example", "examples" -> SourceRole.EXAMPLE;
            case "generated" -> SourceRole.GENERATED;
            default -> SourceRole.TEST;
        };
    }

    @Override
    public String policyVersion() {
        return "java-source-sets:1";
    }
}
