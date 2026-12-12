package kz.kazdream.archmind.analysis.java;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import kz.kazdream.archmind.capability.http.HttpRouteResolver;
import kz.kazdream.archmind.indexing.domain.analysis.AnalysisInput.Origin;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext;
import kz.kazdream.archmind.indexing.domain.analysis.AnalysisContribution;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import org.junit.jupiter.api.Test;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

class SpringGatewayAnalyzerTest {
    @Test
    void bothLayoutsPreserveTheRouteAndIndividualLines() throws IOException {
        String yaml;
        try (var in = getClass().getResourceAsStream("/analysis/rest/application-gateway.yml")) {
            yaml = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        for (var source : List.of(yaml, yaml.replace("      server:\n        webflux:\n", "\n\n"))) {
            var file = file(source);
            var analyzer = new SpringGatewayAnalyzer();
            assertThat(analyzer.supports(file)).isTrue();
            var node = analyzer.analyze(file).nodes().getFirst();
            var ev = node.evidence();
            var route = HttpRouteResolver.Route.from(new ObjectMapper().readValue(node.attributesJson(),
                    new TypeReference<>() {}), new Origin(file.repositoryId(), file.commitSha(), file.path(),
                    ev.startLine(), ev.endLine(), ev.analyzerName(), ev.analyzerVersion()));
            assertThat(route.origins()).extracting(Origin::startLine).contains(7, 8, 9, 10);
            assertThat(ev.inputs()).extracting(input -> input.key()).contains(route.destinationKey());
            var resolver = new HttpRouteResolver();
            assertThat(resolver.resolve("GET", "/edge/api/resources/7", List.of(route)).effectivePath())
                    .isEqualTo("/api/resources/7");
            assertThat(resolver.resolve("POST", "/edge/api/resources/7", List.of(route)).confirmed()).isFalse();
        }
    }

    @Test
    void customFiltersCannotLeakOrConfirm() {
        var file = file("""
                spring.cloud.gateway.routes:
                  - id: route
                    uri: lb://consumer-service
                    predicates: [Path=/edge/**]
                    filters: [Custom=private-value]
                """);
        var route = new SpringGatewayAnalyzer().analyze(file).nodes().getFirst();
        assertThat(route.attributesJson()).contains("UNSUPPORTED").doesNotContain("private-value");
        assertThat(new SpringConfigurationFileAnalyzer().analyze(file).nodes())
                .allSatisfy(node -> assertThat(node.attributesJson()).doesNotContain("private-value"));
    }

    @Test
    void resolvesDestinationEvidenceAndRetainsEveryStepLine() {
        var file = file("""
                spring.cloud.gateway.routes:
                  - id: route
                    uri: ${TARGET_URL}
                    predicates:
                      - Path=/edge/{id}
                      - Method=GET
                    filters:
                      - SetPath=/v1/{id}
                      - StripPrefix=1
                      - PrefixPath=/api
                """);
        var target = new Origin(UUID.randomUUID(), "b".repeat(40), "deployment.yaml", 12, 12, "deployment", "1");
        var spring = new SpringConfigurationFileAnalyzer().contextCollector();
        spring.add(file);
        var context = spring.resolve(spring.build().merge(RepositoryAnalysisContext.declarations(List.of(
                new AnalysisContribution("spring-environment", "target.url", "https://consumer-service", target)))));
        var node = new SpringGatewayAnalyzer().analyze(file, context).nodes().getFirst();
        var ev = node.evidence();
        var route = HttpRouteResolver.Route.from(new ObjectMapper().readValue(node.attributesJson(),
                new TypeReference<>() {}), new Origin(file.repositoryId(), file.commitSha(), file.path(),
                ev.startLine(), ev.endLine(), ev.analyzerName(), ev.analyzerVersion()));
        var bound = route.withDestination(context.configurationProperties().get(route.destinationKey()), ev.origins());
        var decision = new HttpRouteResolver().resolve("GET", "/edge/7", List.of(bound));
        assertThat(decision.effectivePath()).isEqualTo("/api/7");
        assertThat(decision.origins()).contains(target).extracting(Origin::startLine).contains(3, 5, 6, 8, 9, 10);
    }

    @Test
    void computedRouteListsAndMissingUrisRemainCandidates() {
        for (var source : List.of("spring.cloud.gateway.routes: ${ROUTES}",
                "spring.cloud.gateway.routes: [{id: route, predicates: [Path=/**]}]")) {
            var result = new SpringGatewayAnalyzer().analyze(file(source));
            assertThat(result.nodes()).singleElement().satisfies(node -> assertThat(node.attributesJson())
                    .contains("\"destination\":null"));
        }
    }

    private IndexingFileInput file(String content) {
        return new IndexingFileInput(UUID.randomUUID(), UUID.randomUUID(), "main",
                "application-gateway.yml", "a".repeat(40), content);
    }
}
