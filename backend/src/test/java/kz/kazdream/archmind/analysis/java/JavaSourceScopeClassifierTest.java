package kz.kazdream.archmind.analysis.java;

import static org.assertj.core.api.Assertions.assertThat;

import kz.kazdream.archmind.indexing.application.port.out.SourceScopeClassifier.SourceRole;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class JavaSourceScopeClassifierTest {

    @ParameterizedTest
    @CsvSource({
            "module/src/test/java/A.java,TEST",
            "src/test/resources/application.properties,TEST",
            "src/testFixtures/java/Fixture.java,TEST",
            "module/src/integrationTest/resources/application.yml,TEST",
            "src/main/java/Test.java,PRODUCTION",
            "module/src/main/java/example/test/Example.java,PRODUCTION",
            "src/main/resources/application.properties,PRODUCTION",
            "module/build/generated/sources/A.java,GENERATED",
            "target/generated-sources/annotations/A.java,GENERATED",
            "src/generated/java/A.java,GENERATED",
            "examples/demo/src/main/java/A.java,EXAMPLE",
            "module/src/examples/resources/application.yml,EXAMPLE",
            "unknown/A.java,UNKNOWN",
            "src/tested/java/A.java,UNKNOWN",
            "src/test/python/test.py,UNKNOWN",
            "examples/config.toml,UNKNOWN"
    })
    void classifiesConventionalSourceRootsWithoutInferringRolesFromNames(String path, SourceRole role) {
        assertThat(new JavaSourceScopeClassifier().classify(path)).isEqualTo(role);
    }
}
