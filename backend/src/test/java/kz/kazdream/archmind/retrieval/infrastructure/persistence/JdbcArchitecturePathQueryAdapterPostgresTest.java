package kz.kazdream.archmind.retrieval.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.linking.domain.DeterministicUuid;
import kz.kazdream.archmind.linking.domain.PathAvailability;
import kz.kazdream.archmind.linking.domain.ProjectionAvailability;
import kz.kazdream.archmind.linking.domain.StableHash;
import kz.kazdream.archmind.retrieval.domain.GraphVertex;
import kz.kazdream.archmind.retrieval.domain.PathRetrievalRequest;
import kz.kazdream.archmind.retrieval.domain.PathRetrievalResponse;
import kz.kazdream.archmind.support.TestPostgresContainerFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
            "archmind.retrieval.paths.enabled=true",
            "archmind.retrieval.paths.max-interactions=4",
            "archmind.retrieval.paths.limit=10",
            "archmind.retrieval.paths.minimum-interaction-confidence=0.8",
            "archmind.indexing.poll-interval=1h",
            "archmind.ai.embedding.poll-interval=1h",
            "archmind.linking.poll-interval=1h",
            "archmind.linking.startup-scan-delay=1h"
        })
@Testcontainers(disabledWithoutDocker = true)
class JdbcArchitecturePathQueryAdapterPostgresTest {

    private static final Instant NOW = Instant.parse("2026-08-06T06:00:00Z");
    private static final OffsetDateTime DB_NOW = NOW.atOffset(ZoneOffset.UTC);
    private static final UUID TEST_NAMESPACE =
            UUID.fromString("03924cf8-dfb5-5ee1-8994-beb70cc8de27");

    @Container
    static final PostgreSQLContainer<?> POSTGRES = TestPostgresContainerFactory.create();

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    JdbcArchitecturePathQueryAdapter paths;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void setUp() {
        jdbc.sql("TRUNCATE TABLE registered_service, canonical_architecture_resource CASCADE")
                .update();
    }

    @Test
    void followsOnlyTheDeclaredInteractionDirection() {
        ServiceFixture source = createService("source-service", 8_101);
        ServiceFixture consumer = createService("consumer-service", 8_102);
        UUID directedResource = createResource("directed-resource");
        UUID reversedResource = createResource("reversed-resource");

        UUID outgoing = interaction(
                source, directedResource, "directed-source", "PUBLISHES_EVENT",
                "SERVICE_TO_RESOURCE", "0.9500", true);
        UUID incoming = interaction(
                consumer, directedResource, "directed-consumer", "CONSUMES_EVENT",
                "RESOURCE_TO_SERVICE", "0.9500", true);
        interaction(
                source, reversedResource, "reversed-source", "CONSUMES_EVENT",
                "RESOURCE_TO_SERVICE", "0.9900", true);
        interaction(
                consumer, reversedResource, "reversed-consumer", "PUBLISHES_EVENT",
                "SERVICE_TO_RESOURCE", "0.9900", true);

        PathRetrievalResponse response = find(source, consumer);

        assertThat(response.pathAvailability()).isEqualTo(PathAvailability.READY);
        assertThat(response.paths()).singleElement().satisfies(path -> {
            assertThat(path.steps())
                    .extracting(step -> step.interactionId())
                    .containsExactly(outgoing, incoming);
            assertThat(path.steps().getFirst().source().kind())
                    .isEqualTo(GraphVertex.Kind.SERVICE);
            assertThat(path.steps().getFirst().source().serviceId()).isEqualTo(source.id());
            assertThat(path.steps().getLast().target().kind())
                    .isEqualTo(GraphVertex.Kind.SERVICE);
            assertThat(path.steps().getLast().target().serviceId()).isEqualTo(consumer.id());
        });
    }

    @Test
    void rejectsTheRowThatClosesACycle() {
        ServiceFixture source = createService("source-service", 8_201);
        ServiceFixture consumer = createService("consumer-service", 8_202);
        UUID outboundResource = createResource("outbound-resource");
        UUID returnResource = createResource("return-resource");

        UUID outbound = interaction(
                source, outboundResource, "outbound-source", "WRITES_RESOURCE",
                "SERVICE_TO_RESOURCE", "0.9500", true);
        UUID inbound = interaction(
                consumer, outboundResource, "outbound-consumer", "READS_RESOURCE",
                "RESOURCE_TO_SERVICE", "0.9500", true);
        interaction(
                consumer, returnResource, "return-consumer", "WRITES_RESOURCE",
                "SERVICE_TO_RESOURCE", "0.9500", true);
        interaction(
                source, returnResource, "return-source", "READS_RESOURCE",
                "RESOURCE_TO_SERVICE", "0.9500", true);

        PathRetrievalResponse response = find(source, consumer);

        assertThat(response.paths()).singleElement().satisfies(path ->
                assertThat(path.steps())
                        .extracting(step -> step.interactionId())
                        .containsExactly(outbound, inbound));
    }

    @Test
    void ordersEqualScoringPathsDeterministically() {
        ServiceFixture source = createService("source-service", 8_301);
        ServiceFixture firstConsumer = createService("first-consumer-service", 8_302);
        ServiceFixture secondConsumer = createService("second-consumer-service", 8_303);
        UUID firstResource = createResource("first-resource");
        UUID secondResource = createResource("second-resource");

        UUID firstOutgoing = interaction(
                source, firstResource, "first-source", "PUBLISHES_EVENT",
                "SERVICE_TO_RESOURCE", "0.9000", true);
        UUID firstIncoming = interaction(
                firstConsumer, firstResource, "first-consumer", "CONSUMES_EVENT",
                "RESOURCE_TO_SERVICE", "0.9000", true);
        UUID secondOutgoing = interaction(
                source, secondResource, "second-source", "PUBLISHES_EVENT",
                "SERVICE_TO_RESOURCE", "0.9000", true);
        UUID secondIncoming = interaction(
                secondConsumer, secondResource, "second-consumer", "CONSUMES_EVENT",
                "RESOURCE_TO_SERVICE", "0.9000", true);
        Set<UUID> selected = Set.of(source.id(), firstConsumer.id(), secondConsumer.id());

        List<String> firstRead = find(selected).paths().stream()
                .map(path -> path.id())
                .toList();
        List<String> sortedIds = firstRead.stream().sorted().toList();

        assertThat(find(selected).paths())
                .extracting(path -> path.steps().stream()
                        .map(step -> step.interactionId())
                        .toList())
                .containsExactlyInAnyOrder(
                        List.of(firstOutgoing, firstIncoming),
                        List.of(secondOutgoing, secondIncoming));
        assertThat(firstRead).containsExactlyElementsOf(sortedIds);
        for (int attempt = 0; attempt < 4; attempt++) {
            assertThat(find(selected).paths())
                    .extracting(path -> path.id())
                    .containsExactlyElementsOf(firstRead);
        }
    }

    @Test
    void prunesBranchesBelowTheMinimumInteractionConfidence() {
        ServiceFixture source = createService("source-service", 8_401);
        ServiceFixture retainedConsumer = createService("retained-consumer-service", 8_402);
        ServiceFixture prunedConsumer = createService("pruned-consumer-service", 8_403);
        UUID retainedResource = createResource("retained-resource");
        UUID prunedResource = createResource("pruned-resource");

        UUID retainedOutgoing = interaction(
                source, retainedResource, "retained-source", "WRITES_RESOURCE",
                "SERVICE_TO_RESOURCE", "0.8000", true);
        UUID retainedIncoming = interaction(
                retainedConsumer, retainedResource, "retained-consumer", "READS_RESOURCE",
                "RESOURCE_TO_SERVICE", "0.8000", true);
        interaction(
                source, prunedResource, "pruned-source", "WRITES_RESOURCE",
                "SERVICE_TO_RESOURCE", "0.9900", true);
        interaction(
                prunedConsumer, prunedResource, "pruned-consumer", "READS_RESOURCE",
                "RESOURCE_TO_SERVICE", "0.7999", true);

        PathRetrievalResponse response = find(Set.of(
                source.id(), retainedConsumer.id(), prunedConsumer.id()));

        assertThat(response.paths()).singleElement().satisfies(path ->
                assertThat(path.steps())
                        .extracting(step -> step.interactionId())
                        .containsExactly(retainedOutgoing, retainedIncoming));
    }

    @Test
    void stopsRecursiveExpansionAtTheConfiguredMaximumDepth() {
        ServiceFixture source = createService("source-service", 8_451);
        ServiceFixture firstHop = createService("first-hop-service", 8_452);
        ServiceFixture secondHop = createService("second-hop-service", 8_453);
        ServiceFixture beyondLimit = createService("beyond-limit-service", 8_454);
        UUID firstResource = createResource("depth-first-resource");
        UUID secondResource = createResource("depth-second-resource");
        UUID thirdResource = createResource("depth-third-resource");

        interaction(
                source, firstResource, "depth-1", "USES_RESOURCE",
                "SERVICE_TO_RESOURCE", "0.9500", true);
        interaction(
                firstHop, firstResource, "depth-2", "USES_RESOURCE",
                "RESOURCE_TO_SERVICE", "0.9500", true);
        interaction(
                firstHop, secondResource, "depth-3", "USES_RESOURCE",
                "SERVICE_TO_RESOURCE", "0.9500", true);
        interaction(
                secondHop, secondResource, "depth-4", "USES_RESOURCE",
                "RESOURCE_TO_SERVICE", "0.9500", true);
        UUID beyondDepthOutgoing = interaction(
                secondHop, thirdResource, "depth-5", "USES_RESOURCE",
                "SERVICE_TO_RESOURCE", "0.9500", true);
        UUID beyondDepthIncoming = interaction(
                beyondLimit, thirdResource, "depth-6", "USES_RESOURCE",
                "RESOURCE_TO_SERVICE", "0.9500", true);

        PathRetrievalResponse response = find(Set.of(
                source.id(), firstHop.id(), secondHop.id(), beyondLimit.id()));

        assertThat(response.paths()).isNotEmpty().allSatisfy(path -> {
            assertThat(path.steps()).hasSizeLessThanOrEqualTo(4);
            assertThat(path.steps())
                    .extracting(step -> step.interactionId())
                    .doesNotContain(beyondDepthOutgoing, beyondDepthIncoming);
            assertThat(path.steps().getLast().target().serviceId())
                    .isNotEqualTo(beyondLimit.id());
        });
    }

    @Test
    void neverReturnsAnIncompletePathWhenAStepLacksRequiredEvidence() {
        ServiceFixture source = createService("source-service", 8_501);
        ServiceFixture consumer = createService("consumer-service", 8_502);
        UUID resource = createResource("partially-supported-resource");

        interaction(
                source, resource, "supported-source", "PUBLISHES_EVENT",
                "SERVICE_TO_RESOURCE", "0.9500", true);
        interaction(
                consumer, resource, "unsupported-consumer", "CONSUMES_EVENT",
                "RESOURCE_TO_SERVICE", "0.9500", false);

        assertThat(jdbc.sql("SELECT COUNT(*) FROM active_service_resource_interaction")
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);

        PathRetrievalResponse response = find(source, consumer);

        assertThat(response.projectionAvailability()).isEqualTo(ProjectionAvailability.READY);
        assertThat(response.pathAvailability()).isEqualTo(PathAvailability.NO_CONFIRMED_PATH);
        assertThat(response.paths()).isEmpty();
    }

    private PathRetrievalResponse find(ServiceFixture... services) {
        return find(List.of(services).stream()
                .map(ServiceFixture::id)
                .collect(java.util.stream.Collectors.toSet()));
    }

    private PathRetrievalResponse find(Set<UUID> serviceIds) {
        return paths.findPaths(new PathRetrievalRequest(
                "Trace source-service architecture flow",
                "source-service",
                serviceIds));
    }

    private ServiceFixture createService(String key, long projectId) {
        UUID serviceId = id(key);
        UUID repositoryId = id(key + ":repository");
        UUID branchId = id(key + ":branch");
        UUID commitId = id(key + ":source-commit");
        UUID indexedCommitId = id(key + ":indexed-commit");
        UUID fileId = id(key + ":file");
        String commitSha = StableHash.sha256(key).substring(0, 40);
        String path = "src/arbitrary/ArchitectureFacts.txt";

        jdbc.sql("""
                        INSERT INTO registered_service (id, stable_key, display_name)
                        VALUES (:id, :key, :key)
                        """)
                .param("id", serviceId)
                .param("key", key)
                .update();
        jdbc.sql("""
                        INSERT INTO source_repository (
                            id, service_id, stable_key, display_name,
                            provider, remote_uri, default_branch
                        ) VALUES (
                            :id, :serviceId, :stableKey, :displayName,
                            'GITLAB', :remoteUri, 'main'
                        )
                        """)
                .param("id", repositoryId)
                .param("serviceId", serviceId)
                .param("stableKey", key + "-repository")
                .param("displayName", key + " repository")
                .param("remoteUri", "https://git.example.test/neutral/" + key + ".git")
                .update();
        jdbc.sql("""
                        INSERT INTO repository_branch (id, repository_id, name)
                        VALUES (:id, :repositoryId, 'main')
                        """)
                .param("id", branchId)
                .param("repositoryId", repositoryId)
                .update();
        jdbc.sql("""
                        INSERT INTO repository_commit (id, repository_id, commit_sha, committed_at)
                        VALUES (:id, :repositoryId, :commitSha, :committedAt)
                        """)
                .param("id", commitId)
                .param("repositoryId", repositoryId)
                .param("commitSha", commitSha)
                .param("committedAt", DB_NOW)
                .update();
        jdbc.sql("""
                        INSERT INTO indexed_commit (
                            id, service_id, repository_id, branch_id, commit_id,
                            commit_sha, status, completed_at
                        ) VALUES (
                            :id, :serviceId, :repositoryId, :branchId, :commitId,
                            :commitSha, 'SUCCEEDED', :completedAt
                        )
                        """)
                .param("id", indexedCommitId)
                .param("serviceId", serviceId)
                .param("repositoryId", repositoryId)
                .param("branchId", branchId)
                .param("commitId", commitId)
                .param("commitSha", commitSha)
                .param("completedAt", DB_NOW)
                .update();
        jdbc.sql("""
                        INSERT INTO indexed_file (
                            id, indexed_commit_id, service_id, repository_id, commit_sha,
                            path, content_hash, language, status, parser_version, indexed_at
                        ) VALUES (
                            :id, :indexedCommitId, :serviceId, :repositoryId, :commitSha,
                            :path, :contentHash, 'unknown', 'INDEXED', '1.0.0', :indexedAt
                        )
                        """)
                .param("id", fileId)
                .param("indexedCommitId", indexedCommitId)
                .param("serviceId", serviceId)
                .param("repositoryId", repositoryId)
                .param("commitSha", commitSha)
                .param("path", path)
                .param("contentHash", StableHash.sha256(key + ":content"))
                .param("indexedAt", DB_NOW)
                .update();
        jdbc.sql("""
                        INSERT INTO service_catalog_entry (
                            service_id, repository_id, indexed_branch_id,
                            provider, provider_project_id,
                            last_indexed_commit, last_indexing_status
                        ) VALUES (
                            :serviceId, :repositoryId, :branchId,
                            'GITLAB', :projectId, :commitSha, 'SUCCEEDED'
                        )
                        """)
                .param("serviceId", serviceId)
                .param("repositoryId", repositoryId)
                .param("branchId", branchId)
                .param("projectId", projectId)
                .param("commitSha", commitSha)
                .update();
        jdbc.sql("""
                        INSERT INTO architecture_projection_frontier (
                            service_id, indexed_commit_id,
                            requested_generation, completed_generation,
                            status, analysis_contract_version, resolver_set_version,
                            requested_at, completed_at
                        )
                        SELECT :serviceId, :indexedCommitId,
                               1, 1,
                               'READY', contract.analysis_contract_version,
                               contract.resolver_set_version,
                               :completedAt, :completedAt
                        FROM architecture_projection_contract contract
                        WHERE contract.id = 1
                        """)
                .param("serviceId", serviceId)
                .param("indexedCommitId", indexedCommitId)
                .param("completedAt", DB_NOW)
                .update();
        return new ServiceFixture(
                serviceId, repositoryId, indexedCommitId, fileId, commitSha, path);
    }

    private UUID createResource(String key) {
        UUID resourceId = id("resource:" + key);
        jdbc.sql("""
                        INSERT INTO canonical_architecture_resource (
                            id, resource_kind, namespace_key,
                            canonical_key, display_name, attributes
                        ) VALUES (
                            :id, 'GENERIC_RESOURCE', 'test-namespace',
                            :key, :key, '{}'::JSONB
                        )
                        """)
                .param("id", resourceId)
                .param("key", key)
                .update();
        return resourceId;
    }

    private UUID interaction(
            ServiceFixture service,
            UUID resourceId,
            String key,
            String type,
            String direction,
            String confidence,
            boolean completeEvidence) {
        UUID interactionId = id("interaction:" + key);
        UUID evidenceId = id("evidence:" + key);
        jdbc.sql("""
                        INSERT INTO service_resource_interaction (
                            id, service_id, indexed_commit_id, resource_id,
                            interaction_type, status, confidence, stable_key,
                            generation, resolver_name, resolver_version,
                            required_evidence_roles, attributes
                        ) VALUES (
                            :id, :serviceId, :indexedCommitId, :resourceId,
                            :type, 'CONFIRMED', :confidence, :stableKey,
                            1, 'test-resolver', '1.0.0',
                            ARRAY['FACT']::TEXT[],
                            jsonb_build_object('direction', :direction)
                        )
                        """)
                .param("id", interactionId)
                .param("serviceId", service.id())
                .param("indexedCommitId", service.indexedCommitId())
                .param("resourceId", resourceId)
                .param("type", type)
                .param("confidence", new BigDecimal(confidence))
                .param("stableKey", "test:" + key)
                .param("direction", direction)
                .update();
        jdbc.sql("""
                        INSERT INTO evidence (
                            id, service_id, indexed_file_id, repository_id,
                            file_path, start_line, end_line, commit_sha,
                            analyzer_name, analyzer_version, confidence, fingerprint
                        ) VALUES (
                            :id, :serviceId, :fileId, :repositoryId,
                            :filePath, 1, 1, :commitSha,
                            'test-path-analyzer', '1.0.0', 1.0000, :fingerprint
                        )
                        """)
                .param("id", evidenceId)
                .param("serviceId", service.id())
                .param("fileId", service.fileId())
                .param("repositoryId", service.repositoryId())
                .param("filePath", service.path())
                .param("commitSha", service.commitSha())
                .param("fingerprint", StableHash.sha256("evidence:" + key))
                .update();
        jdbc.sql("""
                        INSERT INTO service_resource_interaction_evidence (
                            interaction_id, evidence_id, support_role
                        ) VALUES (:interactionId, :evidenceId, :supportRole)
                        """)
                .param("interactionId", interactionId)
                .param("evidenceId", evidenceId)
                .param("supportRole", completeEvidence ? "FACT" : "UNRELATED")
                .update();
        return interactionId;
    }

    private static UUID id(String name) {
        return DeterministicUuid.v5(TEST_NAMESPACE, name);
    }

    private record ServiceFixture(
            UUID id,
            UUID repositoryId,
            UUID indexedCommitId,
            UUID fileId,
            String commitSha,
            String path) {}
}
