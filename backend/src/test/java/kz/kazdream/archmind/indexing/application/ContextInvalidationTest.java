package kz.kazdream.archmind.indexing.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;
import kz.kazdream.archmind.analysis.asyncapi.AsyncApiFileAnalyzer;
import kz.kazdream.archmind.analysis.java.JavaEventDataFileAnalyzer;
import kz.kazdream.archmind.analysis.java.JavaRestFileAnalyzer;
import kz.kazdream.archmind.analysis.java.SpringConfigurationFileAnalyzer;
import kz.kazdream.archmind.analysis.sql.SqlSchemaFileAnalyzer;
import kz.kazdream.archmind.indexing.domain.analysis.AnalysisInput;
import kz.kazdream.archmind.indexing.domain.analysis.AnalysisInput.Origin;
import kz.kazdream.archmind.indexing.domain.analysis.AnalysisInput.State;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedNode;
import kz.kazdream.archmind.indexing.domain.analysis.FileAnalysisResult;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext;
import kz.kazdream.archmind.indexing.domain.analysis.StagedReplacement;
import kz.kazdream.archmind.indexing.domain.technology.FileTechnologyDetection;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class ContextInvalidationTest {
    private final UUID service = UUID.randomUUID(), repo = UUID.randomUUID();
    private final AnalyzerPipeline pipeline = new AnalyzerPipeline(List.of(
            new SpringConfigurationFileAnalyzer(), new JavaRestFileAnalyzer(),
            new JavaEventDataFileAnalyzer(), new SqlSchemaFileAnalyzer()));
    private final IndexingFileInput listener = file("Consumer.java", """
            import org.springframework.kafka.annotation.KafkaListener;
            class Consumer {
                @KafkaListener(topics = "${events.resource.topic}")
                void receive(String payload) {}
            }
            """);

    @Test
    void feignUrlChangesInvalidateOnlyTheClientAndKeepThePropertyOrigin() {
        var client = file("Source.java", """
                import org.springframework.cloud.openfeign.FeignClient;
                import org.springframework.web.bind.annotation.GetMapping;
                @FeignClient(name="ignored", url="${remote.url}")
                interface Source { @GetMapping("/resources/{id}") String fetch(); }
                """);
        var missing = pipeline.prepareContext(List.of(client));
        var before = file("application.yml", "remote:\n  url: http://previous-service");
        var after = file("application.yml", "remote:\n  url: https://user:password@consumer-service/api?debug=hidden");
        var a = pipeline.prepareContext(List.of(client, before));
        var b = pipeline.prepareContext(List.of(client, after));
        assertThat(pipeline.parserVersion(client, a)).isNotIn(
                pipeline.parserVersion(client, b), pipeline.parserVersion(client, missing));
        var call = pipeline.analyze(client, b).nodes().stream()
                .filter(node -> node.attributesJson().contains("HTTP_CLIENT_CALL")).findFirst().orElseThrow();
        assertThat(call.attributesJson()).contains("consumer-service", "/api/resources/{id}", "PENDING_LINKING")
                .doesNotContain("user:password", "hidden", "ignored");
        assertThat(call.evidence().origins()).anyMatch(o -> o.path().equals("application.yml") && o.startLine() == 2)
                .anyMatch(o -> o.path().equals("Source.java") && o.startLine() == 3);
        assertThat(pipeline.analyze(client, b).inputs()).extracting(AnalysisInput::key).containsExactly("remote.url");
        var ambiguous = pipeline.prepareContext(List.of(after, file("application-prod.yml", before.content())));
        assertThat(pipeline.analyze(client, ambiguous).inputs()).anyMatch(i -> i.state() == State.AMBIGUOUS);
        for (var context : List.of(missing, ambiguous)) {
            assertThat(pipeline.analyze(client, context).nodes()).anySatisfy(node ->
                    assertThat(node.attributesJson()).contains("UNRESOLVED", "remote.url").doesNotContain("ignored"));
        }
    }

    @Test
    void propertyChangeInvalidatesUnchangedListener() {
        var a = pipeline.prepareContext(List.of(listener, config("resource.changed.v1")));
        var b = pipeline.prepareContext(List.of(listener, config("resource.changed.v2")));
        var fresh = pipeline.analyze(listener, b);
        assertThat(fresh.nodes()).extracting(AnalyzedNode::displayName)
                .contains("resource.changed.v2").doesNotContain("resource.changed.v1");
        assertThat(pipeline.parserVersion(listener, a)).isNotEqualTo(pipeline.parserVersion(listener, b));
        assertThat(pipeline.parserVersion(listener, b)).hasSizeLessThanOrEqualTo(120);
        var claim = fresh.relations().getFirst().evidence();
        assertThat(claim.startLine()).isEqualTo(3);
        assertThat(claim.origins()).singleElement().satisfies(origin -> {
            assertThat(origin.path()).isEqualTo("application.properties");
            assertThat(origin.startLine()).isEqualTo(1);
            assertThat(origin.repositoryId()).isEqualTo(repo);
            assertThat(origin.commitSha()).isEqualTo(listener.commitSha());
        });
        var unrelated = file("Other.java", "class Other {}");
        assertThat(pipeline.parserVersion(unrelated, a)).isEqualTo(pipeline.parserVersion(unrelated, b));
        assertThat(pipeline.analyze(unrelated, b).inputs()).isEmpty();
    }

    @Test
    void conflictingAndSharedDeclarationsRetainAllOriginsAndRemovalRestoresTheSurvivor() {
        var empty = pipeline.prepareContext(List.of(listener));
        var base = config("resource.changed");
        var other = file("application-prod.properties", "events.resource.topic=resource.other");
        var current = pipeline.prepareContext(List.of(base));
        var added = pipeline.prepareContext(List.of(other));
        var incremental = pipeline.mergeContext(current, added);
        var full = pipeline.prepareContext(List.of(other, listener, base));
        assertThat(topicInput(empty).state()).isEqualTo(State.MISSING);
        assertThat(topicInput(empty).origins()).isEmpty();
        assertThat(topicInput(incremental).state()).isEqualTo(State.AMBIGUOUS);
        assertThat(topicInput(incremental).origins()).extracting(Origin::path)
                .containsExactlyInAnyOrder(base.path(), other.path());
        assertThat(pipeline.analyze(listener, incremental)).isEqualTo(pipeline.analyze(listener, full));
        assertThat(pipeline.analyze(listener, full).relations()).isEmpty();
        assertThat(pipeline.parserVersion(listener, incremental)).isEqualTo(pipeline.parserVersion(listener, full));
        assertThat(pipeline.parserVersion(listener, current)).isNotIn(
                pipeline.parserVersion(listener, incremental), pipeline.parserVersion(listener, empty));
        var surviving = RepositoryAnalysisContext.declarations(incremental.contributions(base.path()));
        assertThat(pipeline.analyze(listener, pipeline.mergeContext(surviving, empty)))
                .isEqualTo(pipeline.analyze(listener, current));
        var shared = pipeline.prepareContext(List.of(base, file(other.path(), base.content())));
        assertThat(topicInput(shared).state()).isEqualTo(State.RESOLVED);
        assertThat(pipeline.analyze(listener, shared).relations().getFirst().evidence().origins()).hasSize(2);
    }

    @Test
    void aChangedEnvironmentReevaluatesSurvivingPlaceholdersAndKeepsBothRanges() {
        var properties = file("application.yml", """
                other:
                  topic: other
                events:
                  resource:
                    topic: ${RESOURCE_TOPIC}
                """);
        var env = file("deploy/k8s/app.yaml", """
                kind: Deployment
                metadata:
                  name: consumer
                env:
                  - name: RESOURCE_TOPIC
                    value: resource.changed
                """);
        var missing = pipeline.prepareContext(List.of(properties));
        assertThat(topicInput(missing).state()).isEqualTo(State.UNRESOLVED);
        var merged = pipeline.mergeContext(missing, pipeline.prepareContext(List.of(env)));
        var fresh = pipeline.prepareContext(List.of(env, properties, listener));
        assertThat(pipeline.analyze(listener, merged)).isEqualTo(pipeline.analyze(listener, fresh));
        var origins = pipeline.analyze(listener, merged).relations().getFirst().evidence().origins();
        assertThat(origins).extracting(Origin::path).containsExactly(properties.path(), env.path());
        assertThat(origins).extracting(Origin::startLine).containsExactly(5, 5);
        assertThat(origins).extracting(Origin::endLine).containsExactly(5, 6);
    }

    @Test
    void entityRenameAmbiguityAndRemovalInvalidateRepositoryQueries() {
        var repository = file("ResourceStore.java", """
                import org.springframework.data.jpa.repository.JpaRepository;
                interface ResourceStore extends JpaRepository<Resource, Long> {}
                """);
        var entity = file("Resource.java", """
                import jakarta.persistence.*;
                @Entity @Table(name="resources")
                class Resource {}
                """);
        var renamed = file(entity.path(), entity.content().replace("resources", "new_resources"));
        var a = pipeline.prepareContext(List.of(repository, entity));
        var b = pipeline.prepareContext(List.of(repository, renamed));
        var conflict = pipeline.prepareContext(List.of(entity, file("other/Resource.java", renamed.content())));
        assertThat(pipeline.parserVersion(repository, a)).isNotEqualTo(pipeline.parserVersion(repository, b));
        assertThat(pipeline.analyze(repository, b).relations()).hasSize(2).allSatisfy(relation -> {
            assertThat(relation.target().stableKey()).contains("new_resources");
            assertThat(relation.evidence().origins()).extracting(Origin::path).containsExactly(entity.path());
        });
        assertThat(pipeline.analyze(repository, conflict).relations()).isEmpty();
        assertThat(pipeline.analyze(repository, RepositoryAnalysisContext.empty()).relations()).isEmpty();
    }

    @Test
    void clusterAndDatabaseIdentityInvalidateOnlyTheirOwnConsumers() {
        var ddl = file("schema.sql", "CREATE TABLE resources (id BIGINT);");
        var a = pipeline.prepareContext(List.of(config("resource.changed")));
        var cluster = pipeline.prepareContext(List.of(config("resource.changed\nspring.kafka.bootstrap-servers=host:9092")));
        var database = pipeline.prepareContext(List.of(config(
                "resource.changed\nspring.datasource.url=jdbc:postgresql://host:5432/main")));
        assertThat(pipeline.parserVersion(listener, a)).isNotEqualTo(pipeline.parserVersion(listener, cluster));
        assertThat(pipeline.parserVersion(ddl, cluster)).isEqualTo(pipeline.parserVersion(ddl, a));
        assertThat(pipeline.parserVersion(ddl, database)).isNotEqualTo(pipeline.parserVersion(ddl, a));
        assertThat(pipeline.analyze(ddl, database).nodes().getFirst().evidence().origins())
                .extracting(Origin::startLine).containsExactly(2);
    }

    @Test
    void malformedContextFailsWithoutLeakingContentButUnsupportedFilesStayEmpty() {
        for (var invalid : List.of(file("application.yml", "invalid: [secret-value"),
                file("Malformed.java", "class Invalid {"))) {
            assertThatThrownBy(() -> pipeline.prepareContext(List.of(invalid)))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageNotContaining("secret-value");
        }
        var unsupported = file("unknown.file", "no capability");
        var context = pipeline.prepareContext(List.of(unsupported));
        assertThat(pipeline.analyze(unsupported, context)).isEqualTo(FileAnalysisResult.empty());
        assertThat(pipeline.parserVersion(unsupported, context)).isEqualTo("unsupported");
    }

    @Test
    void failedParsesDoNotLookLikeValidEmptyFiles() {
        var adapters = new AnalyzerPipeline(List.of(new kz.kazdream.archmind.analysis.java.JavaRestFileAnalyzer(),
                new kz.kazdream.archmind.analysis.java.OpenApiFileAnalyzer()));
        for (var invalid : List.of(file("openapi.yml", "openapi: [secret-value"),
                file("Malformed.java", "class Invalid {"))) {
            assertThatThrownBy(() -> adapters.analyze(invalid))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageNotContaining("secret-value");
        }
        assertThat(adapters.analyze(file("Other.java", "class Other {}")).nodes()).isEmpty();
        assertThat(adapters.analyze(file("openapi.yml", "openapi: 3.0.0\npaths: {}")).nodes()).isEmpty();
    }

    @Test
    void credentialsAndConfigurationCannotEnterStagedTextChunks() {
        var analyzer = new SourceTextFileAnalyzer();
        for (var input : List.of(file(".env.local", "VALUE=private"),
                file("settings.json", "{\"password\":\"private\"}"),
                file("App.java", "class App { String apiKey = \"private\"; }"),
                file("settings.toml", "value = 'private'"))) {
            assertThat(analyzer.analyze(input).chunks()).isEmpty();
        }
        assertThat(analyzer.analyze(file("App.java", "class App {}")).chunks()).hasSize(1);
    }

    @Test
    void stagedContextContainsOnlySanitizedDeclarationsAndLookupMetadata() {
        var config = file("application.properties", """
                spring.datasource.password=secret-value
                external.token=secret-value
                external.url=${REMOTE_URL:https://user:secret-value@host/path}
                public.setting=${PRIVATE_TOKEN:secret-value}
                events.resource.topic=resource.changed
                """);
        var context = pipeline.prepareContext(List.of(config, listener));
        var json = new ObjectMapper();
        for (var source : List.of(config, listener)) {
            var staged = StagedReplacement.of(source, pipeline.parserVersion(source, context),
                    pipeline.analyze(source, context), FileTechnologyDetection.empty(source.path()));
            String payload = json.writeValueAsString(staged);
            assertThat(payload).doesNotContain("secret-value");
            assertThat(json.readValue(payload, StagedReplacement.class)).isEqualTo(staged);
        }
    }

    @Test
    void removedCompanionDoesNotLeakEarlierContractObservations() {
        var contracts = new AnalyzerPipeline(List.of(new AsyncApiFileAnalyzer()));
        var root = file("asyncapi.yml", """
                asyncapi: 2.6.0
                channels:
                  records:
                    subscribe:
                      operationId: sendRecord
                      message: {$ref: './definitions.json#/first'}
                """);
        var companion = file("definitions.json", "{\"first\":{\"name\":\"Record\"}}");
        var full = contracts.prepareContext(List.of(root, companion));
        assertThat(contracts.analyze(companion, full).nodes()).isNotEmpty();
        var next = contracts.prepareContext(List.of(root));
        assertThat(contracts.analyze(companion, next).nodes()).isEmpty();
        assertThat(next.snapshotNodesByFile()).containsKey(RepositoryAnalysisContext.SnapshotFile.of(root));
    }

    private AnalysisInput topicInput(RepositoryAnalysisContext context) {
        return pipeline.analyze(listener, context).inputs().stream()
                .filter(input -> input.key().equals("events.resource.topic")).findFirst().orElseThrow();
    }

    private IndexingFileInput config(String topic) {
        return file("application.properties", "events.resource.topic=" + topic);
    }

    private IndexingFileInput file(String path, String content) {
        return new IndexingFileInput(service, repo, "main", path, "b".repeat(40), content);
    }
}
