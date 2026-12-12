package kz.kazdream.archmind.environment.infrastructure;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.time.Instant;
import java.util.*;
import kz.kazdream.archmind.analysis.deployment.*;
import kz.kazdream.archmind.analysis.java.SpringEnvironmentResolver;
import kz.kazdream.archmind.environment.application.*;
import kz.kazdream.archmind.environment.domain.Binding;
import kz.kazdream.archmind.environment.infrastructure.persistence.*;
import kz.kazdream.archmind.source.application.port.in.SourceLinkPort;
import kz.kazdream.archmind.source.domain.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.web.server.ResponseStatusException;

@EnabledIfEnvironmentVariable(named = "FACT_TEST_DB_URL", matches = ".+")
class JdbcHttpJourneyIT extends ProjectionFixture {
    private String destination = "gateway-service";
    private String predicate = "GET";
    private static final String CONFIG = "src/main/resources/application.yml";

    @Test void resolvesOnlyTheCurrentDeclaredJourney() {
        addDeployment();
        var gateway = peer("gateway-service", 3);
        var consumer = peer("consumer-service", 4);
        var properties = new EnvironmentProperties(true, List.of(new EnvironmentProperties.Source(SourceProvider.GITHUB, 2)),
                List.of(binding("stage"), gateway, consumer));
        var bindings = new JdbcBindingStore(jdbc, properties, List.of(new DeploymentSelectors.Validator()));
        store = new JdbcEnvironmentStore(jdbc, tx);
        refresh = new EnvironmentRefresh(bindings, new BindingResolver(bindings), store, (coordinates, sha) -> {
            var files = files((int) coordinates.projectId());
            return SourceRepositorySnapshot.streamed(new SourceCommit(sha, null, Instant.EPOCH),
                    List.copyOf(files.keySet()), files::get);
        }, List.of(new KubernetesAnalyzer()), List.of(new SpringEnvironmentResolver()));
        var links = mock(SourceLinkPort.class);
        when(links.create(any(), any(), any(), any(), any(), any())).thenReturn("https://example.test/file");
        var query = new EnvironmentQuery(refresh, store, links);
        String revision = publish();
        var page = query.graph("stage", revision, service, null, 10, "", "");
        var path = page.journeys().getFirst();
        assertThat(path.confirmed()).isTrue();
        assertThat(path.steps()).extracting(s -> s.serviceName())
                .containsExactly("source-service", "gateway-service", "consumer-service");
        assertThat(path.steps()).allSatisfy(s -> assertThat(s.evidence()).isNotEmpty());
        assertThat(path.steps().getFirst().evidence()).anyMatch(c -> c.repositoryId().equals(repo)
                && c.commitSha().equals("b".repeat(40)) && c.path().equals("deploy/app.yaml") && c.startLine() > 1);
        assertThat(path.steps().getFirst().evidence()).anyMatch(c -> c.path().endsWith("Caller.java") && c.startLine() == 5);
        assertThat(path.steps().get(1).evidence()).anyMatch(c -> c.repositoryId().equals(gateway.applicationRepo())
                && c.commitSha().equals("3".repeat(40)) && c.path().equals(CONFIG) && c.startLine() == 8);
        assertThat(path.steps().getLast().evidence()).anyMatch(c -> c.repositoryId().equals(consumer.applicationRepo())
                && c.commitSha().equals("4".repeat(40)) && c.startLine() == 3);
        assertThat(path.steps().getLast().path()).isEqualTo("/api/resources/7");
        assertThat(query.ask("stage", revision, consumer.applicationService(), "HTTP_CALLERS", null)
                .page().journeys()).containsExactly(path);
        assertThat(query.graph("stage", revision, null, null, 10, "GET /api/resources/7", "")
                .journeys()).containsExactly(path);

        String question = "HTTP_CALLERS GET /api/resources/{id}";
        var turn = query.ask("stage", revision, consumer.applicationService(), question, null);
        assertThat(turn.page().journeys()).containsExactly(path);
        assertThat(query.ask("stage", revision, consumer.applicationService(),
                "HTTP_CALLERS GET /api/resources/other", null).page().journeys()).isEmpty();
        var first = query.graph("stage", revision, service, null, 1, "", "");
        assertThat(first.journeys()).containsExactly(path);
        assertThat(query.graph("stage", revision, service, first.nextCursor(), 1, "", "").edges())
                .containsExactlyElementsOf(page.edges());

        destination = "unknown";
        advance(deployment, "c");
        assertThatThrownBy(() -> query.graph("stage", revision, service, null, 10, "", ""))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(query.graph("stage", publish(), service, null, 10, "", "").journeys())
                .singleElement().matches(j -> !j.confirmed());
        destination = "gateway-service";
        advance(deployment, "d");
        assertThat(query.graph("stage", publish(), service, null, 10, "", "").journeys().getFirst().confirmed()).isTrue();
        assertThat(query.turn("stage", revision, turn.turnId())).isEqualTo(turn);
        predicate = "POST";
        advance(gateway.applicationService(), "e");
        assertThat(query.graph("stage", publish(), service, null, 10, "", "").journeys())
                .singleElement().matches(j -> !j.confirmed());
    }

    private String publish() {
        refresh.sweep();
        assertThat(refresh.runOne()).isTrue();
        return refresh.current("stage").orElseThrow().revision();
    }

    private void advance(UUID id, String digit) {
        String sha = digit.repeat(40);
        jdbc.sql("INSERT INTO repository_commit(id,repository_id,commit_sha) SELECT gen_random_uuid(), repository_id, ? FROM service_catalog_entry WHERE service_id=?").params(sha, id).update();
        jdbc.sql("""
                INSERT INTO indexed_commit(id,service_id,repository_id,branch_id,commit_id,commit_sha,status,completed_at)
                SELECT gen_random_uuid(),c.service_id,c.repository_id,c.indexed_branch_id,r.id,r.commit_sha,'SUCCEEDED',now()
                FROM service_catalog_entry c JOIN repository_commit r USING(repository_id)
                WHERE c.service_id=? AND r.commit_sha=?
                """).params(id, sha).update();
        jdbc.sql("UPDATE service_catalog_entry SET last_indexed_commit=?,last_indexing_status='SUCCEEDED' WHERE service_id=?").params(sha, id).update();
        bump(id);
    }

    private Binding peer(String name, int project) {
        UUID id = UUID.randomUUID(), repository = UUID.randomUUID(), branch = UUID.randomUUID();
        jdbc.sql("INSERT INTO registered_service(id,stable_key,display_name) VALUES (?,?,?)").params(id, name, name).update();
        jdbc.sql("""
                INSERT INTO source_repository(id,service_id,stable_key,display_name,provider,remote_uri)
                VALUES (?,?,?,?,'GITHUB',?)
                """).params(repository, id, name, name, "https://github.example/team/" + name).update();
        jdbc.sql("INSERT INTO repository_branch(id,repository_id,name) VALUES (?,?,'main')").params(branch, repository).update();
        jdbc.sql("""
                INSERT INTO service_catalog_entry(service_id,repository_id,indexed_branch_id,provider,provider_project_id,
                    last_indexing_status) VALUES (?,?,?,'GITHUB',?,'NOT_INDEXED')
                """).params(id, repository, branch, project).update();
        advance(id, String.valueOf(project));
        var selectors = new HashMap<>(binding("stage").selectors());
        selectors.put("workload", name);
        return new Binding(UUID.randomUUID(), "stage", id, repository, deployment, repo, "kubernetes", selectors);
    }

    private Map<String,String> files(int project) {
        return switch (project) {
            case 1 -> Map.of(CONFIG, "resource.url: ${RESOURCE_BASE_URL}", "src/main/java/Caller.java", """
                    import org.springframework.cloud.openfeign.FeignClient;
                    import org.springframework.web.bind.annotation.GetMapping;
                    @FeignClient(name="unused", url="${resource.url}")
                    interface Caller {
                        @GetMapping("/edge/api/resources/7") String load();
                    }
                    """);
            case 2 -> Map.of("deploy/app.yaml", manifest("stage").replace("https://one", "https://" + destination)
                    + "---\n" + manifest("stage").replace("name: resource", "name: gateway-service")
                    + "---\n" + manifest("stage").replace("name: resource", "name: consumer-service"));
            case 3 -> Map.of(CONFIG, """
                    spring:
                      application: {name: gateway-service}
                      cloud:
                        gateway:
                          routes:
                            - id: resource
                              uri: http://consumer-service
                              predicates: [Path=/edge/api/resources/**, Method=%s]
                              filters: [StripPrefix=1]
                    """.formatted(predicate));
            case 4 -> Map.of(CONFIG, "spring.application.name: consumer-service", "src/main/java/Handler.java", """
                    import org.springframework.web.bind.annotation.*;
                    @RestController class Handler {
                        @GetMapping("/api/resources/{id}") String load() { return ""; }
                    }
                    """);
            default -> throw new AssertionError();
        };
    }
}
