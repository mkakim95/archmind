package kz.kazdream.archmind.analysis.java;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import kz.kazdream.archmind.indexing.application.AnalyzerPipeline;
import kz.kazdream.archmind.indexing.domain.analysis.AnalysisInput;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import org.junit.jupiter.api.Test;

class HttpBindingResolverTest {
    private final AnalyzerPipeline pipeline = new AnalyzerPipeline(List.of(
            new SpringConfigurationFileAnalyzer(), new JavaRestFileAnalyzer()));
    private final UUID service = UUID.randomUUID(), repo = UUID.randomUUID();

    @Test
    void contextPathParticipatesInEndpointIdentityAndInvalidation() {
        var controller = file("Handler.java", """
                import org.springframework.web.bind.annotation.*;
                @RestController class Handler { @GetMapping("/resources") String fetch(){return "";} }
                """);
        var before = pipeline.prepareContext(List.of(controller));
        var after = pipeline.prepareContext(List.of(controller,
                file("application.properties", "server.servlet.context-path=/v1")));
        assertThat(pipeline.parserVersion(controller, before)).isNotEqualTo(pipeline.parserVersion(controller, after));
        assertThat(pipeline.analyze(controller, before).relations().getFirst().target().stableKey())
                .isEqualTo("api:GET:/resources");
        var endpoint = pipeline.analyze(controller, after).relations().getFirst();
        assertThat(endpoint.target().stableKey()).isEqualTo("api:GET:/v1/resources");
        assertThat(endpoint.evidence().origins()).extracting(AnalysisInput.Origin::path)
                .containsExactly("application.properties");
    }

    @Test
    void qualifiedClientTracksBeanAndPropertyIncludingMissingAndDuplicateFactories() {
        var caller = file("Caller.java", """
                import org.springframework.beans.factory.annotation.Qualifier;
                import org.springframework.web.reactive.function.client.WebClient;
                class Caller {
                    private final WebClient client;
                    Caller(@Qualifier("remote") WebClient configured) { this.client = configured; }
                    void invoke() { client.get().uri("/resources"); }
                }
                """);
        var beans = file("Clients.java", """
                import org.springframework.context.annotation.Bean;
                import org.springframework.beans.factory.annotation.Value;
                import org.springframework.web.reactive.function.client.WebClient;
                class Clients {
                    @Bean("remote") WebClient client(@Value("${remote.url}") String url) {
                        return WebClient.builder().baseUrl(url).build();
                    }
                    @Bean("other") WebClient other() { return WebClient.create("https://ignored"); }
                }
                """);
        var config = file("application.properties", "remote.url=https://consumer-service/api");
        var missing = pipeline.prepareContext(List.of(caller, config));
        var single = pipeline.mergeContext(missing, pipeline.prepareContext(List.of(beans)));
        var duplicate = pipeline.mergeContext(single, pipeline.prepareContext(List.of(
                file("Duplicate.java", beans.content()))));
        assertThat(pipeline.parserVersion(caller, single)).isNotIn(
                pipeline.parserVersion(caller, missing), pipeline.parserVersion(caller, duplicate));
        assertThat(pipeline.analyze(caller, missing).inputs()).extracting(AnalysisInput::state)
                .containsExactly(AnalysisInput.State.MISSING);
        assertThat(pipeline.analyze(caller, single).nodes()).singleElement().satisfies(node -> {
            assertThat(node.attributesJson()).contains("consumer-service/api/resources").doesNotContain("ignored");
            assertThat(node.evidence().origins()).extracting(AnalysisInput.Origin::path)
                    .containsExactlyInAnyOrder("Clients.java", "application.properties");
        });
        var blocked = pipeline.analyze(caller, duplicate);
        assertThat(blocked.inputs()).extracting(AnalysisInput::state).containsExactly(AnalysisInput.State.AMBIGUOUS);
        assertThat(blocked.nodes().getFirst().attributesJson()).contains("UNRESOLVED").doesNotContain("consumer-service");
    }

    @Test
    void absoluteRequestOverridesBaseAndDynamicRequestsCannotInheritIt() {
        var file = file("Calls.java", """
                import org.springframework.web.reactive.function.client.WebClient;
                class Calls {
                    final WebClient client = WebClient.create("https://user:password@base/api?debug=hidden");
                    void run(String dynamic) {
                        var alias = client;
                        alias.get().uri("/resources/{id}", 1);
                        client.get().uri("https://other:secret@override/items/{id}?debug=private", 1);
                        client.get().uri(dynamic);
                        client.get().uri("/prefix", builder -> builder.path(dynamic).build());
                    }
                }
                """);
        var calls = pipeline.analyze(file);
        assertThat(calls.inputs()).isEmpty();
        assertThat(calls.toString()).doesNotContain("password", "secret", "hidden", "private");
        assertThat(calls.nodes()).hasSize(4);
        assertThat(calls.nodes().getFirst().attributesJson()).contains("base/api/resources/{id}");
        assertThat(calls.nodes().getFirst().evidence().origins()).extracting(AnalysisInput.Origin::startLine)
                .containsExactly(3, 5);
        assertThat(calls.nodes().get(1).attributesJson()).contains("override/items/{id}").doesNotContain("base");
        assertThat(calls.nodes().subList(2, 4)).allSatisfy(n -> assertThat(n.attributesJson())
                .contains("UNRESOLVED").doesNotContain("targetIdentity"));
    }

    @Test
    void explicitFeignUrlWinsAndUnresolvedOrSecretExpressionsNeverFallBackToName() {
        var config = file("application.properties", "spring.cloud.openfeign.client.config.remote.url=http://configured");
        var context = pipeline.prepareContext(List.of(config));
        var caller = file("Client.java", """
                import org.springframework.cloud.openfeign.FeignClient;
                import org.springframework.web.bind.annotation.GetMapping;
                @FeignClient(name="remote") interface DefaultClient { @GetMapping("/one") String a(); }
                @FeignClient(name="remote", url="https://explicit/root") interface Literal { @GetMapping("/two") String b(); }
                @FeignClient(name="remote", url="${missing}") interface Absent { @GetMapping("/three") String c(); }
                @FeignClient(name="remote", url="${token:private}") interface Secret { @GetMapping("/four") String d(); }
                """);
        var calls = pipeline.analyze(caller, context).nodes();
        assertThat(calls).hasSize(4);
        assertThat(calls.getFirst().attributesJson()).contains("configured/one");
        assertThat(calls.get(1).attributesJson()).contains("explicit/root/two").doesNotContain("configured");
        assertThat(calls.subList(2, 4)).allSatisfy(n -> assertThat(n.attributesJson())
                .contains("UNRESOLVED").doesNotContain("targetIdentity", "remote", "private", "configured"));
    }

    @Test
    void profileAndWorkloadValuesRequireExplicitEnvironmentSelection() {
        var client = file("Client.java", """
                import org.springframework.cloud.openfeign.FeignClient;
                import org.springframework.web.bind.annotation.GetMapping;
                @FeignClient(name="unused", url="${remote.url}") interface Client { @GetMapping("/r") String read(); }
                """);
        var profile = file("application-stage.yml", "remote.url: https://stage-service");
        var base = file("application.yml", "remote.url: ${REMOTE_URL}");
        var workload = file("deploy/k8s/service.yaml", """
                kind: Deployment
                env:
                  - name: REMOTE_URL
                    value: https://stage-service
                """);
        for (var context : List.of(pipeline.prepareContext(List.of(profile)),
                pipeline.prepareContext(List.of(base, workload)))) {
            assertThat(pipeline.analyze(client, context).nodes().getFirst().attributesJson())
                    .contains("UNRESOLVED", "remote.url").doesNotContain("stage-service", "unused");
            assertThat(JavaRestFileAnalyzer.forEnvironment().analyze(client, context).nodes().getFirst().attributesJson())
                    .contains("PENDING_LINKING", "stage-service/r");
        }
    }

    private IndexingFileInput file(String path, String source) {
        return new IndexingFileInput(service, repo, "main", path, "a".repeat(40), source);
    }
}
