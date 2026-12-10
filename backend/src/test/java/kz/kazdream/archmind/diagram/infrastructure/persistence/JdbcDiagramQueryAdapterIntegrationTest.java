package kz.kazdream.archmind.diagram.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.knowledge.domain.ArchitectureNode;
import kz.kazdream.archmind.knowledge.domain.ArchitectureRelation;
import kz.kazdream.archmind.knowledge.domain.Evidence;
import kz.kazdream.archmind.knowledge.domain.NodeType;
import kz.kazdream.archmind.knowledge.domain.RelationType;
import kz.kazdream.archmind.knowledge.infrastructure.persistence.JdbcKnowledgeRepository;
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
import kz.kazdream.archmind.support.TestPostgresContainerFactory;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
            "archmind.indexing.poll-interval=1h",
            "archmind.ai.embedding.poll-interval=1h"
        })
@Testcontainers(disabledWithoutDocker = true)
class JdbcDiagramQueryAdapterIntegrationTest {

    private static final Instant NOW = Instant.parse("2026-07-22T12:00:00Z");
    private static final OffsetDateTime DB_NOW = NOW.atOffset(ZoneOffset.UTC);

    @Container
    static final PostgreSQLContainer<?> POSTGRES = TestPostgresContainerFactory.create();

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JdbcKnowledgeRepository knowledge;

    @Autowired
    JdbcDiagramQueryAdapter queries;

    private ServiceFixture orders;
    private ServiceFixture billing;

    @BeforeEach
    void setUp() {
        jdbc.sql("TRUNCATE TABLE registered_service CASCADE").update();
        orders = service("orders", 801, "a");
        billing = service("billing", 802, "b");
    }

    @Test
    void queriesOnlyInScopeSupportedRelationsWithAboveThresholdEvidence() {
        Evidence ordersEvidence = evidence(orders, "1", new BigDecimal("0.9500"));
        Evidence billingEvidence = evidence(billing, "2", new BigDecimal("0.9600"));
        ArchitectureNode source = supportedNode(
                orders, NodeType.CODE_SYMBOL, "architecture", "Orders architecture", ordersEvidence);
        Map<RelationType, ArchitectureNode> targets = new LinkedHashMap<>();
        targets.put(RelationType.EXPOSES_API, supportedNode(
                orders, NodeType.API_ENDPOINT, "POST /orders", "POST /orders", ordersEvidence));
        targets.put(RelationType.CALLS_HTTP, supportedNode(
                billing, NodeType.API_ENDPOINT, "POST /resources", "POST /resources", billingEvidence));
        targets.put(RelationType.PRODUCES_EVENT, supportedNode(
                orders, NodeType.KAFKA_TOPIC, "order.created", "order.created", ordersEvidence));
        targets.put(RelationType.CONSUMES_EVENT, supportedNode(
                orders, NodeType.KAFKA_TOPIC, "resource.changed", "resource.changed", ordersEvidence));
        targets.put(RelationType.READS_TABLE, supportedNode(
                orders,
                NodeType.DATABASE_TABLE,
                "public.customer",
                "public.customer",
                """
                        {"definition":{"source":"SQL_DDL","columns":[{"name":"id","databaseType":"BIGINT"}]}}
                        """,
                ordersEvidence));
        targets.put(RelationType.WRITES_TABLE, supportedNode(
                orders, NodeType.DATABASE_TABLE, "public.order", "public.order", ordersEvidence));
        targets.put(RelationType.REFERENCES_TABLE, supportedNode(
                orders, NodeType.DATABASE_TABLE, "public.reference", "public.reference", ordersEvidence));

        int relationIndex = 10;
        for (Map.Entry<RelationType, ArchitectureNode> entry : targets.entrySet()) {
            ArchitectureRelation relation = relation(
                    orders.id(), source, entry.getValue(), entry.getKey(), relationIndex++);
            knowledge.attachRelationEvidence(relation.id(), ordersEvidence);
        }

        ArchitectureNode weakTarget = supportedNode(
                orders, NodeType.DATABASE_TABLE, "public.weak", "public.weak", ordersEvidence);
        ArchitectureRelation weak = relation(
                orders.id(), source, weakTarget, RelationType.READS_TABLE, relationIndex++);
        knowledge.attachRelationEvidence(
                weak.id(), evidence(orders, "3", new BigDecimal("0.4000")));
        relation(orders.id(), source, weakTarget, RelationType.WRITES_TABLE, relationIndex);

        var all = queries.findVerifiedRelations(
                Set.of(orders.id(), billing.id()),
                EnumSet.allOf(RelationType.class),
                0.6);

        assertThat(all).hasSize(RelationType.values().length);
        assertThat(all).extracting(relation -> relation.type())
                .containsExactlyInAnyOrder(java.util.Arrays.stream(RelationType.values())
                        .map(Enum::name)
                        .toArray(String[]::new));
        assertThat(all)
                .filteredOn(relation -> RelationType.READS_TABLE.name().equals(relation.type()))
                .singleElement()
                .satisfies(relation -> assertThat(relation.target().attributes())
                        .extractingByKey("definition")
                        .asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.MAP)
                        .containsEntry("source", "SQL_DDL")
                        .containsEntry("evidenceId", ordersEvidence.id().toString()));
        assertThat(all).allSatisfy(relation -> {
            assertThat(relation.evidence()).isNotEmpty();
            assertThat(relation.evidence()).allSatisfy(item -> {
                assertThat(item.confidence()).isGreaterThanOrEqualTo(0.6);
                assertThat(item.filePath()).startsWith("src/main/java/");
            });
        });

        var ordersOnly = queries.findVerifiedRelations(
                Set.of(orders.id()), EnumSet.allOf(RelationType.class), 0.6);
        assertThat(ordersOnly).hasSize(RelationType.values().length - 1);
        assertThat(ordersOnly).noneMatch(
                relation -> RelationType.CALLS_HTTP.name().equals(relation.type()));
    }

    private ArchitectureNode supportedNode(
            ServiceFixture fixture,
            NodeType type,
            String key,
            String label,
            Evidence evidence) {
        return supportedNode(fixture, type, key, label, "{}", evidence);
    }

    private ArchitectureNode supportedNode(
            ServiceFixture fixture,
            NodeType type,
            String key,
            String label,
            String attributes,
            Evidence evidence) {
        ArchitectureNode node = knowledge.upsertNode(new ArchitectureNode(
                UUID.randomUUID(),
                fixture.id(),
                type,
                key,
                label,
                attributes,
                NOW,
                NOW));
        return knowledge.upsertNodeWithEvidence(node, evidence).node();
    }

    private ArchitectureRelation relation(
            UUID serviceId,
            ArchitectureNode source,
            ArchitectureNode target,
            RelationType type,
            int index) {
        return knowledge.upsertRelation(new ArchitectureRelation(
                UUID.randomUUID(),
                serviceId,
                source.id(),
                target.id(),
                type,
                type.name().toLowerCase() + "-" + index,
                "{}",
                NOW,
                NOW));
    }

    private Evidence evidence(
            ServiceFixture fixture, String fingerprintCharacter, BigDecimal confidence) {
        return new Evidence(
                UUID.randomUUID(),
                fixture.id(),
                fixture.fileId(),
                fixture.repositoryId(),
                fixture.path(),
                1,
                4,
                fixture.commitSha(),
                "diagram-integration-fixture",
                "1.0.0",
                confidence,
                fingerprintCharacter.repeat(64),
                null,
                NOW);
    }

    private ServiceFixture service(String key, long projectId, String shaCharacter) {
        UUID serviceId = UUID.randomUUID();
        UUID repositoryId = UUID.randomUUID();
        UUID branchId = UUID.randomUUID();
        UUID commitId = UUID.randomUUID();
        UUID indexedCommitId = UUID.randomUUID();
        UUID fileId = UUID.randomUUID();
        String commitSha = shaCharacter.repeat(40);
        String path = "src/main/java/" + Character.toUpperCase(key.charAt(0)) + key.substring(1)
                + "Architecture.java";
        jdbc.sql("""
                        INSERT INTO registered_service (id, stable_key, display_name)
                        VALUES (:id, :key, :name)
                        """)
                .param("id", serviceId)
                .param("key", key)
                .param("name", key)
                .update();
        jdbc.sql("""
                        INSERT INTO source_repository (
                            id, service_id, stable_key, display_name,
                            provider, remote_uri, default_branch
                        ) VALUES (
                            :id, :serviceId, :key, :name,
                            'GITLAB', :uri, 'main'
                        )
                        """)
                .param("id", repositoryId)
                .param("serviceId", serviceId)
                .param("key", key + "-repo")
                .param("name", key + " repository")
                .param("uri", "https://gitlab.example.com/team/" + key + ".git")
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
                            :path, :contentHash, 'java', 'INDEXED', '1.0.0', :indexedAt
                        )
                        """)
                .param("id", fileId)
                .param("indexedCommitId", indexedCommitId)
                .param("serviceId", serviceId)
                .param("repositoryId", repositoryId)
                .param("commitSha", commitSha)
                .param("path", path)
                .param("contentHash", shaCharacter.repeat(64))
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
        return new ServiceFixture(serviceId, repositoryId, fileId, commitSha, path);
    }

    private record ServiceFixture(
            UUID id, UUID repositoryId, UUID fileId, String commitSha, String path) {}
}
