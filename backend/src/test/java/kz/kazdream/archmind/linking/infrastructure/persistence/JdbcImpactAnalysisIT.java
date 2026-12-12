package kz.kazdream.archmind.linking.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.analysis.java.JavaEventDataFileAnalyzer;
import kz.kazdream.archmind.analysis.java.JavaRestFileAnalyzer;
import kz.kazdream.archmind.analysis.java.SpringConfigurationFileAnalyzer;
import kz.kazdream.archmind.capability.database.DatabaseArchitectureLinkResolver;
import kz.kazdream.archmind.capability.http.HttpArchitectureLinkResolver;
import kz.kazdream.archmind.capability.kafka.KafkaArchitectureLinkResolver;
import kz.kazdream.archmind.impact.application.ImpactAnalysis;
import kz.kazdream.archmind.impact.infrastructure.persistence.ImpactStore;
import kz.kazdream.archmind.indexing.application.AnalyzerPipeline;
import kz.kazdream.archmind.indexing.application.SourceTextFileAnalyzer;
import kz.kazdream.archmind.indexing.application.port.out.FileAnalyzer;
import kz.kazdream.archmind.indexing.domain.IndexingJob;
import kz.kazdream.archmind.indexing.domain.IndexingJobStatus;
import kz.kazdream.archmind.indexing.domain.IndexingJobType;
import kz.kazdream.archmind.indexing.domain.IndexingTrigger;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext;
import kz.kazdream.archmind.indexing.domain.technology.FileTechnologyDetection;
import kz.kazdream.archmind.indexing.infrastructure.persistence.JdbcIndexingFileStore;
import kz.kazdream.archmind.knowledge.application.port.out.KnowledgeWriteOperations;
import kz.kazdream.archmind.linking.application.port.out.ArchitectureLinkResolver;
import kz.kazdream.archmind.linking.domain.ResolvedInteraction;
import kz.kazdream.archmind.source.application.SourceLinkService;
import kz.kazdream.archmind.source.domain.SourceProvider;
import kz.kazdream.archmind.source.infrastructure.github.GitHubSourceLinkBuilder;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** PostgreSQL test; point FACT_TEST_DB_* at an empty, migrated test database. */
class JdbcImpactAnalysisIT {
    private static final String SHA = "a".repeat(40);
    private static final String CONFIG = """
            spring.kafka.bootstrap-servers=broker.example:9092
            spring.datasource.url=jdbc:postgresql://database.example:5432/resources
            """;
    private static final String HANDLER = """
            import org.springframework.kafka.annotation.KafkaListener;
            import org.springframework.jdbc.core.JdbcTemplate;
            class Handler {
                JdbcTemplate jdbcTemplate;
                @KafkaListener(topics="resource.changed")
                void handle(String message) {
                    jdbcTemplate.query("SELECT * FROM public.resources", row -> null);
                    jdbcTemplate.update("INSERT INTO public.resources(id) VALUES (1)");
                }
            }
            """;

    @Test
    void sourceFactsReachScopedImpactWithExactEvidenceAndDisappearAfterReplacement() throws Exception {
        var db = new DriverManagerDataSource(System.getenv("FACT_TEST_DB_URL"),
                System.getenv("FACT_TEST_DB_USER"), System.getenv("FACT_TEST_DB_PASSWORD"));
        var jdbc = JdbcClient.create(db);
        var mapper = new ObjectMapper();
        var catalog = new ClassPathResource("retrieval/fact-search.sql").getContentAsString(StandardCharsets.UTF_8);
        try (var beans = new AnnotationConfigApplicationContext()) {
            beans.registerBean(JdbcClient.class, () -> jdbc);
            beans.registerBean(NamedParameterJdbcTemplate.class, () -> new NamedParameterJdbcTemplate(db));
            beans.scan("kz.kazdream.archmind.knowledge.infrastructure.persistence");
            beans.refresh();
            var files = new JdbcIndexingFileStore(jdbc, mapper, beans.getBean(KnowledgeWriteOperations.class));
            var projection = new JdbcArchitectureProjectionStore(jdbc, new JdbcTemplate(db), mapper,
                    new CanonicalResourceOrphanCleaner(jdbc));
            var store = new ImpactStore(jdbc, new SourceLinkService(List.of(new GitHubSourceLinkBuilder())),
                    List.of(new KafkaArchitectureLinkResolver(), new DatabaseArchitectureLinkResolver(), new HttpArchitectureLinkResolver()),
                    new AnalyzerPipeline(List.of(new SourceTextFileAnalyzer(), new JavaEventDataFileAnalyzer(), new JavaRestFileAnalyzer())));
            new TransactionTemplate(new DataSourceTransactionManager(db)).executeWithoutResult(tx -> {
                tx.setRollbackOnly();
                jdbc.sql(catalog).update();
                // The catalog fixture also has unrelated, identically named observations.
                var source = job(jdbc, "source-service");
                var consumer = job(jdbc, "consumer-service");
                var scope = Set.of(source.serviceId(), consumer.serviceId());
                var properties = new SpringConfigurationFileAnalyzer();
                var config = input(consumer, "application.properties", CONFIG);
                var collector = properties.contextCollector();
                collector.add(config);
                var context = collector.build();
                write(files, consumer, config, properties, context);
                write(files, consumer, input(consumer, "src/Handler.java", HANDLER), new JavaEventDataFileAnalyzer(), context);
                write(files, source, input(source, "src/Handler.java", HANDLER), new JavaEventDataFileAnalyzer(), RepositoryAnalysisContext.empty());
                write(files, source, input(source, "src/Endpoint.java", """
                        import org.springframework.web.bind.annotation.*;
                        @RestController class Endpoint {
                            @GetMapping("/api/items") String get() { return ""; }
                        }
                        """), new JavaRestFileAnalyzer(), RepositoryAnalysisContext.empty());
                write(files, consumer, input(consumer, "src/Client.java", """
                        import org.springframework.cloud.openfeign.FeignClient;
                        import org.springframework.web.bind.annotation.GetMapping;
                        @FeignClient(name="source-service") interface Client {
                            @GetMapping("/api/items") String get();
                        }
                        """), new JavaRestFileAnalyzer(), RepositoryAnalysisContext.empty());
                publish(jdbc, mapper, projection, source);
                publish(jdbc, mapper, projection, consumer);
                var edges = store.edges(scope);
                Object current = tx.createSavepoint();
                jdbc.sql("UPDATE service_catalog_entry SET publication_generation=publication_generation+1 WHERE service_id=:id")
                        .param("id", consumer.serviceId()).update();
                assertThat(store.edges(scope)).noneMatch(edge -> edge.serviceId().equals(consumer.serviceId()));
                tx.rollbackToSavepoint(current);
                var subscription = edges.stream().filter(e -> e.interactionType().equals("CONSUMES_EVENT")).findFirst().orElseThrow();
                var topic = store.resource(subscription.resourceId(), scope).orElseThrow();
                assertThat(topic.displayName()).isEqualTo("resource.changed");
                assertThat(subscription.serviceId()).isEqualTo(consumer.serviceId());
                assertThat(edges).filteredOn(e -> e.interactionType().equals("CONSUMES_EVENT")).hasSize(1);
                var relationId = jdbc.sql("""
                        SELECT r.id FROM architecture_relation r JOIN architecture_relation_evidence re ON re.relation_id=r.id
                        JOIN evidence e ON e.id=re.evidence_id WHERE r.service_id=:service AND r.relation_type='CONSUMES_EVENT'
                        AND e.file_path='src/Handler.java'
                        """).param("service", consumer.serviceId()).query(UUID.class).single();
                assertThat(store.resolve(consumer.serviceId(), List.of(relationId))).containsExactly(topic);
                assertThat(store.resolve(source.serviceId(), List.of(relationId))).isEmpty();
                // Reconcile rows published by the pre-fact-support resolver set, whose content hash is unchanged.
                jdbc.sql("DELETE FROM service_resource_interaction_fact WHERE interaction_id=:id")
                        .param("id", subscription.id()).update();
                jdbc.sql("UPDATE architecture_projection_frontier SET resolver_set_version=repeat('0',64) WHERE service_id=:id")
                        .param("id", consumer.serviceId()).update();
                publish(jdbc, mapper, projection, consumer);
                assertThat(store.resolve(consumer.serviceId(), List.of(relationId))).containsExactly(topic);
                UUID unknownRoot = jdbc.sql("""
                        SELECT resource_id FROM active_service_resource_interaction
                        WHERE service_id=:id AND interaction_type='CONSUMES_EVENT' AND status='PROBABLE'
                        """).param("id", source.serviceId()).query(UUID.class).single();
                assertThat(store.resource(unknownRoot, scope)).isEmpty();
                var detail = store.steps(Set.of(subscription.id()), scope).get(subscription.id());
                assertThat(detail.evidence()).anySatisfy(e -> {
                    assertThat(e.repositoryId()).isEqualTo(consumer.repositoryId());
                    assertThat(e.commitSha()).isEqualTo(SHA);
                    assertThat(e.filePath()).isEqualTo("src/Handler.java");
                    assertThat(e.startLine()).isEqualTo(5);
                    assertThat(e.endLine()).isEqualTo(9);
                    assertThat(e.url()).endsWith("/blob/" + SHA + "/src/Handler.java#L5-L9");
                });
                assertThat(store.nameMatches(topic.id(), scope)).singleElement().satisfies(match -> {
                    assertThat(match.serviceId()).isEqualTo(source.serviceId());
                    assertThat(match.evidence()).extracting(ImpactStore.Evidence::filePath).contains("src/Handler.java");
                });
                assertThat(store.nameMatches(topic.id(), Set.of(consumer.serviceId()))).isEmpty();
                assertThat(edges).extracting(e -> e.interactionType()).contains("CALLS_HTTP", "EXPOSES_API", "READS_TABLE", "WRITES_TABLE");
                assertThat(store.edges(Set.of(consumer.serviceId()))).noneMatch(e -> e.interactionType().equals("CALLS_HTTP"));
                var analysis = new ImpactAnalysis(store, new JdbcProjectionReadinessQueryAdapter(jdbc),
                        List.of(new KafkaArchitectureLinkResolver(), new HttpArchitectureLinkResolver(), new DatabaseArchitectureLinkResolver()));
                var result = analysis.analyze(topic.id(), null, 10);
                assertThat(result.coverage().ready()).isEqualTo(2);
                assertThat(result.services()).filteredOn(s -> s.serviceId().equals(consumer.serviceId())).singleElement()
                        .satisfies(s -> assertThat(s.status()).isEqualTo("CONFIRMED"));
                assertThat(result.services()).filteredOn(s -> s.serviceId().equals(source.serviceId())).singleElement()
                        .satisfies(s -> assertThat(s.status()).isEqualTo("CANDIDATE"));
                var paths = analysis.paths(topic.id(), source.serviceId(), result.revision(), null, 10);
                assertThat(paths.paths()).anySatisfy(path -> {
                    assertThat(path.status()).isEqualTo("CANDIDATE");
                    assertThat(path.steps()).extracting(ImpactAnalysis.Step::interactionType)
                            .containsExactly("CONSUMES_EVENT", "CALLS_HTTP", "EXPOSES_API");
                    assertThat(path.steps()).extracting(ImpactAnalysis.Step::gapBefore).containsExactly(false, true, false);
                });
                var read = edges.stream().filter(e -> e.interactionType().equals("READS_TABLE")).findFirst().orElseThrow();
                var table = analysis.analyze(read.resourceId(), null, 10);
                assertThat(table.matches()).isEmpty();
                assertThat(table.services()).filteredOn(s -> s.serviceId().equals(consumer.serviceId())).singleElement()
                        .satisfies(s -> assertThat(s.roles()).contains("READS_TABLE", "WRITES_TABLE"));
                verifyCardAndDirectPaths(jdbc, analysis, consumer, table, "DATABASE_TABLE", "src/Handler.java",
                        Set.of("READS_TABLE", "WRITES_TABLE"));
                var publishedEndpoint = edges.stream().filter(e -> e.interactionType().equals("EXPOSES_API")).findFirst().orElseThrow();
                var http = analysis.analyze(publishedEndpoint.resourceId(), null, 10);
                verifyCardAndDirectPaths(jdbc, analysis, source, http, "API_ENDPOINT", "src/Endpoint.java", Set.of("CALLS_HTTP"));
                var otherConfig = input(source, "application.properties",
                        "spring.kafka.bootstrap-servers=other-broker.example:9092");
                var otherCollector = properties.contextCollector();
                otherCollector.add(otherConfig);
                var otherContext = otherCollector.build();
                write(files, source, otherConfig, properties, otherContext);
                write(files, source, input(source, "src/Handler.java", HANDLER), new JavaEventDataFileAnalyzer(), otherContext);
                publish(jdbc, mapper, projection, source);
                var otherSubscription = store.edges(scope).stream()
                        .filter(e -> e.interactionType().equals("CONSUMES_EVENT") && e.serviceId().equals(source.serviceId()))
                        .findFirst().orElseThrow();
                assertThat(otherSubscription.resourceId()).isNotEqualTo(topic.id());
                assertThat(store.nameMatches(topic.id(), scope)).isEmpty();
                assertThat(analysis.analyze(otherSubscription.resourceId(), null, 10).services())
                        .filteredOn(ImpactAnalysis.Row::direct).extracting(ImpactAnalysis.Row::serviceId).containsExactly(source.serviceId());
                String revision = store.revision(scope);
                var next = advanceRevision(jdbc, consumer, "b".repeat(40));
                files.deletePath(next.serviceId(), next.repositoryId(), "src/Handler.java", Instant.now());
                publish(jdbc, mapper, projection, next);
                assertThat(store.edges(scope)).noneMatch(e -> e.id().equals(subscription.id()));
                assertThat(store.steps(Set.of(subscription.id()), scope)).isEmpty();
                assertThat(store.revision(scope)).isNotEqualTo(revision);
                jdbc.sql("UPDATE architecture_projection_frontier SET status='PENDING' WHERE service_id=:source")
                        .param("source", source.serviceId()).update();
                var endpoint = edges.stream().filter(e -> e.interactionType().equals("EXPOSES_API")).findFirst().orElseThrow();
                var remaining = analysis.analyze(endpoint.resourceId(), null, 10);
                assertThat(remaining.coverage().ready()).isEqualTo(1);
                assertThat(remaining.coverage().skipped()).singleElement()
                        .satisfies(s -> assertThat(s.reason()).isEqualTo("PENDING"));
                assertThat(store.unsupportedServices(scope)).isEmpty();
                jdbc.sql("UPDATE indexed_file SET parser_version='unsupported;technology=unsupported' WHERE service_id=:id")
                        .param("id", consumer.serviceId()).update();
                assertThat(store.unsupportedServices(scope)).containsExactly(consumer.serviceId());
                var noneReady = analysis.analyze(endpoint.resourceId(), null, 10);
                assertThat(noneReady.coverage().total()).isEqualTo(2);
                assertThat(noneReady.coverage().ready()).isZero();
                assertThat(noneReady.services()).isEmpty();
                assertThat(detail.evidence()).allMatch(e -> e.url().contains("/blob/" + SHA + "/"));
            });
        }
    }

    @Test
    void coverageDistinguishesTextOnlyFilesFromArchitectureFactsOnTheCatalogBranch() throws Exception {
        var db = new DriverManagerDataSource(System.getenv("FACT_TEST_DB_URL"),
                System.getenv("FACT_TEST_DB_USER"), System.getenv("FACT_TEST_DB_PASSWORD"));
        var jdbc = JdbcClient.create(db);
        var pipeline = new AnalyzerPipeline(List.of(new SourceTextFileAnalyzer(), new JavaRestFileAnalyzer()));
        var store = new ImpactStore(jdbc, new SourceLinkService(List.of(new GitHubSourceLinkBuilder())), List.of(), pipeline);
        var catalog = new ClassPathResource("retrieval/fact-search.sql").getContentAsString(StandardCharsets.UTF_8);
        new TransactionTemplate(new DataSourceTransactionManager(db)).executeWithoutResult(tx -> {
            tx.setRollbackOnly();
            jdbc.sql(catalog).update();
            var owner = job(jdbc, "source-service");
            var scope = Set.of(owner.serviceId());
            var python = input(owner, "src/handler.py", "def handle(): pass");
            String textVersion = pipeline.parserVersion(python);
            assertThat(pipeline.analyze(python).chunks()).isNotEmpty();
            assertThat(pipeline.analyze(python).nodes()).isEmpty();
            for (var version : List.of(textVersion, textVersion + ";technology=unsupported", "unsupported")) {
                jdbc.sql("UPDATE indexed_file SET parser_version=:version WHERE service_id=:id")
                        .param("version", version).param("id", owner.serviceId()).update();
                assertThat(store.unsupportedServices(scope)).containsExactly(owner.serviceId());
            }
            var java = input(owner, "src/Handler.java", "class Handler {}");
            var insert = """
                    INSERT INTO indexed_file(id, indexed_commit_id, service_id, repository_id, commit_sha, path, content_hash,
                                             parser_version,indexed_at)
                    VALUES(gen_random_uuid(),:revision,:service,:repo,:sha,:path,repeat('b',64),:version,now())
                    """;
            jdbc.sql(insert).param("revision", owner.indexedCommitId()).param("service", owner.serviceId())
                    .param("repo", owner.repositoryId()).param("sha", SHA).param("path", java.path())
                    .param("version", pipeline.parserVersion(java)).update();
            assertThat(store.unsupportedServices(scope)).isEmpty();
            jdbc.sql("UPDATE indexed_file SET parser_version='source-text@unknown' WHERE service_id=:id")
                    .param("id", owner.serviceId()).update();
            assertThat(store.unsupportedServices(scope)).isEmpty();
            jdbc.sql("UPDATE indexed_file SET parser_version=:version WHERE service_id=:id")
                    .param("version", textVersion).param("id", owner.serviceId()).update();
            var beforeOtherBranch = store.revision(scope);
            var otherRevision = jdbc.sql("""
                    WITH b AS (
                        INSERT INTO repository_branch(id,repository_id,name) VALUES(gen_random_uuid(),:repo,'other')
                        RETURNING id
                    )
                    INSERT INTO indexed_commit(id,service_id,repository_id,branch_id,commit_id,commit_sha,status,completed_at)
                    SELECT gen_random_uuid(),:service,:repo,b.id,ic.commit_id,ic.commit_sha,'SUCCEEDED',now()
                    FROM b CROSS JOIN indexed_commit ic WHERE ic.id=:current
                    RETURNING id
                    """).param("repo",owner.repositoryId()).param("service",owner.serviceId()).param("current",owner.indexedCommitId())
                    .query(UUID.class).single();
            jdbc.sql(insert).param("revision", otherRevision).param("service", owner.serviceId()).param("repo", owner.repositoryId())
                    .param("sha", SHA).param("path","src/Other.java").param("version",pipeline.parserVersion(java)).update();
            assertThat(store.unsupportedServices(scope)).containsExactly(owner.serviceId());
            assertThat(store.revision(scope)).isEqualTo(beforeOtherBranch);
            jdbc.sql("UPDATE indexed_file SET retired_at=now(),status='RETIRED' WHERE indexed_commit_id=:current")
                    .param("current", owner.indexedCommitId()).update();
            assertThat(store.revision(scope)).isNotEqualTo(beforeOtherBranch);
            assertThat(store.unsupportedServices(scope)).isEmpty();
            jdbc.sql("""
                    INSERT INTO indexing_job(id,indexed_commit_id,job_type,trigger_type,status,idempotency_key,provider,
                                             provider_project_id,repository_url,branch_name,finished_at)
                    VALUES(gen_random_uuid(),:revision,'FULL','MANUAL','COMPLETED','empty-full-index','GITHUB',1,
                           'https://github.example/team/source-service','main',now())
                    """).param("revision",owner.indexedCommitId()).update();
            assertThat(store.unsupportedServices(scope)).containsExactly(owner.serviceId());
        });
    }

    private static void verifyCardAndDirectPaths(JdbcClient jdbc, ImpactAnalysis analysis, IndexingJob cardOwner,
                                                 ImpactAnalysis.Result result, String factType, String file, Set<String> roles) {
        var facts = jdbc.sql("""
                SELECT DISTINCT n.id FROM supported_architecture_node n
                JOIN architecture_node_evidence ne ON ne.node_id=n.id
                JOIN active_evidence e ON e.id=ne.evidence_id
                WHERE n.service_id=:owner AND n.node_type=:kind AND e.file_path=:path
                """).param("owner", cardOwner.serviceId()).param("kind", factType).param("path", file).query(UUID.class).list();
        assertThat(analysis.resolve(cardOwner.serviceId(), facts).resources()).containsExactly(result.resource());
        var direct = result.services().stream().filter(ImpactAnalysis.Row::direct).toList();
        assertThat(direct).singleElement().satisfies(row -> {
            assertThat(row.serviceName()).isEqualTo("consumer-service");
            assertThat(row.roles()).containsExactlyInAnyOrderElementsOf(roles);
            var paths = analysis.paths(result.resource().id(), row.serviceId(), result.revision(), null, 10);
            assertThat(paths.paths()).filteredOn(path -> path.status().equals("CONFIRMED"))
                    .extracting(path -> path.steps().getFirst().interactionType()).containsExactlyInAnyOrderElementsOf(roles);
        });
    }

    private static IndexingFileInput input(IndexingJob job, String path, String source) {
        return new IndexingFileInput(job.serviceId(), job.repositoryId(), job.branch(), path, job.targetCommitSha(), source);
    }

    private static void write(JdbcIndexingFileStore files, IndexingJob job, IndexingFileInput file,
                              FileAnalyzer analyzer, RepositoryAnalysisContext context) {
        files.replace(job, file, null, analyzer.version(), analyzer.analyze(file, context),
                FileTechnologyDetection.empty(file.path()), "fixture", Instant.now());
    }

    private static IndexingJob advanceRevision(JdbcClient jdbc, IndexingJob previous, String sha) {
        var revision = jdbc.sql("""
                INSERT INTO repository_commit(id, repository_id, commit_sha) VALUES(gen_random_uuid(),:repo,:sha)
                RETURNING id
                """).param("repo", previous.repositoryId()).param("sha", sha).query(UUID.class).single();
        jdbc.sql("""
                INSERT INTO indexed_commit(id, service_id, repository_id, branch_id, commit_id, commit_sha, status, completed_at)
                VALUES(gen_random_uuid(),:service,:repo,:branch,:revision,:sha,'SUCCEEDED',now())
                """).param("service", previous.serviceId()).param("repo", previous.repositoryId()).param("branch", previous.branchId())
                .param("revision", revision).param("sha", sha).update();
        jdbc.sql("UPDATE service_catalog_entry SET last_indexed_commit=:sha WHERE service_id=:id")
                .param("sha", sha).param("id", previous.serviceId()).update();
        return job(jdbc, "consumer-service");
    }

    private static IndexingJob job(JdbcClient jdbc, String serviceName) {
        return jdbc.sql("""
                SELECT s.id, c.repository_id, c.indexed_branch_id, i.id AS indexed_commit, i.commit_sha, r.remote_uri
                FROM registered_service s JOIN service_catalog_entry c ON c.service_id=s.id
                JOIN indexed_commit i ON i.service_id=s.id AND i.commit_sha=c.last_indexed_commit JOIN source_repository r ON r.id=c.repository_id
                WHERE s.display_name=:name
                """).param("name", serviceName).query((rs, row) -> new IndexingJob(UUID.randomUUID(),
                rs.getObject("indexed_commit", UUID.class), rs.getObject("id", UUID.class),
                rs.getObject("repository_id", UUID.class), rs.getObject("indexed_branch_id", UUID.class),
                SourceProvider.GITHUB, 1, rs.getString("remote_uri"), "main", rs.getString("commit_sha"), null, "fixture",
                IndexingJobType.FULL, IndexingTrigger.MANUAL, IndexingJobStatus.RUNNING,
                0, 0, 0, 0, 0, 0, 0, 0, 0, Instant.now(), null, null, null, null, Instant.now(), null, null, null, UUID.randomUUID())).single();
    }

    private static void publish(JdbcClient jdbc, ObjectMapper mapper, JdbcArchitectureProjectionStore projection, IndexingJob job) {
        long generation = jdbc.sql("""
                INSERT INTO architecture_projection_frontier(service_id,indexed_commit_id,requested_generation,status)
                VALUES(:service,:revision,1,'PENDING') ON CONFLICT (service_id) DO UPDATE SET
                status='PENDING',indexed_commit_id=excluded.indexed_commit_id,
                requested_generation=architecture_projection_frontier.requested_generation+1
                RETURNING requested_generation
                """).param("service", job.serviceId()).param("revision", job.indexedCommitId()).query(Long.class).single();
        var facts = new JdbcArchitectureLinkingFactQueryAdapter(jdbc, mapper);
        List<ResolvedInteraction> interactions = new ArrayList<>();
        for (ArchitectureLinkResolver resolver : List.of(new KafkaArchitectureLinkResolver(),
                new HttpArchitectureLinkResolver(), new DatabaseArchitectureLinkResolver())) {
            var access = facts.open(job.serviceId(), job.indexedCommitId(), resolver.requiredFacts());
            resolver.resolve(access.context(), access.hydrator()).forEach(candidate ->
                    interactions.add(candidate.toResolvedInteraction(job.serviceId(), resolver.name(), resolver.version())));
        }
        var contract = jdbc.sql("SELECT analysis_contract_version, resolver_set_version FROM architecture_projection_contract").query().singleRow();
        assertThat(projection.replace(job.serviceId(), job.indexedCommitId(), generation,
                (Integer) contract.get("analysis_contract_version"), (String) contract.get("resolver_set_version"), interactions)).isTrue();
    }
}
