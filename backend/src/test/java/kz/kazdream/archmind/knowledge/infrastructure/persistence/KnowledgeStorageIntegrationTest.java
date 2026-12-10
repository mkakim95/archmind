package kz.kazdream.archmind.knowledge.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import kz.kazdream.archmind.knowledge.domain.ArchitectureNode;
import kz.kazdream.archmind.knowledge.domain.ArchitectureRelation;
import kz.kazdream.archmind.knowledge.domain.CodeChunk;
import kz.kazdream.archmind.knowledge.domain.EmbeddingLifecycle;
import kz.kazdream.archmind.knowledge.domain.EmbeddingStatus;
import kz.kazdream.archmind.knowledge.domain.Evidence;
import kz.kazdream.archmind.knowledge.domain.NodeType;
import kz.kazdream.archmind.knowledge.domain.RelationType;
import kz.kazdream.archmind.llm.EmbeddingProperties;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import kz.kazdream.archmind.support.TestPostgresContainerFactory;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Testcontainers(disabledWithoutDocker = true)
class KnowledgeStorageIntegrationTest {

    private static final Instant NOW = Instant.parse("2026-07-20T12:00:00Z");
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
    JdbcKnowledgeRepository repository;

    @Autowired
    Flyway flyway;

    @Test
    void migrationEnablesPgvectorWithTheApprovedEmbeddingContract() {
        flyway.validate();

        assertThat(jdbc.sql("SELECT COUNT(*) FROM pg_extension WHERE extname = 'vector'")
                        .query(Integer.class)
                        .single())
                .isOne();
        assertThat(jdbc.sql("""
                                SELECT COUNT(*)
                                FROM information_schema.columns
                                WHERE table_schema = 'public'
                                  AND table_name = 'chunk_embedding'
                                  AND column_name = 'embedding'
                                  AND udt_name = 'vector'
                                """)
                        .query(Integer.class)
                        .single())
                .isOne();
        assertThat(jdbc.sql("""
                                SELECT format_type(attribute.atttypid, attribute.atttypmod)
                                FROM pg_attribute attribute
                                JOIN pg_class relation ON relation.oid = attribute.attrelid
                                JOIN pg_namespace namespace ON namespace.oid = relation.relnamespace
                                WHERE namespace.nspname = 'public'
                                  AND relation.relname = 'chunk_embedding'
                                  AND attribute.attname = 'embedding'
                                """)
                        .query(String.class)
                        .single())
                .isEqualTo("vector(768)");
        assertThat(jdbc.sql("""
                                SELECT COUNT(*)
                                FROM pg_indexes
                                WHERE schemaname = 'public'
                                  AND indexname = 'idx_chunk_embedding_cosine_hnsw'
                                  AND indexdef ILIKE '%hnsw%'
                                  AND indexdef ILIKE '%vector_cosine_ops%'
                                """)
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    @ParameterizedTest
    @EnumSource(NodeType.class)
    void persistsEverySupportedNodeType(NodeType type) {
        UUID serviceId = insertService("node-" + type.name().toLowerCase());
        ArchitectureNode saved = repository.upsertNode(new ArchitectureNode(
                UUID.randomUUID(),
                serviceId,
                type,
                "stable-" + type.name().toLowerCase(),
                type.name(),
                "{}",
                NOW,
                NOW));

        assertThat(saved.type()).isEqualTo(type);
    }

    @ParameterizedTest
    @EnumSource(RelationType.class)
    void persistsEverySupportedRelationType(RelationType type) {
        UUID serviceId = insertService("relation-" + type.name().toLowerCase());
        ArchitectureNode source = repository.upsertNode(node(serviceId, "source"));
        ArchitectureNode target = repository.upsertNode(node(serviceId, "target"));

        ArchitectureRelation saved = repository.upsertRelation(new ArchitectureRelation(
                UUID.randomUUID(),
                serviceId,
                source.id(),
                target.id(),
                type,
                source.stableKey() + "->" + target.stableKey() + ":" + type,
                "{}",
                NOW,
                NOW));

        assertThat(saved.type()).isEqualTo(type);
    }

    @Test
    void permitsAnOwningServiceToCallAnEndpointInAnotherService() {
        UUID callerServiceId = insertService("cross-service-caller");
        UUID calleeServiceId = insertService("cross-service-callee");
        ArchitectureNode caller = repository.upsertNode(node(callerServiceId, "caller"));
        ArchitectureNode endpoint = repository.upsertNode(new ArchitectureNode(
                UUID.randomUUID(),
                calleeServiceId,
                NodeType.API_ENDPOINT,
                "GET /resources/{id}",
                "Get resource",
                "{\"method\":\"GET\",\"path\":\"/resources/{id}\"}",
                NOW,
                NOW));

        ArchitectureRelation relation = repository.upsertRelation(new ArchitectureRelation(
                UUID.randomUUID(),
                callerServiceId,
                caller.id(),
                endpoint.id(),
                RelationType.CALLS_HTTP,
                "caller->resources:get-by-id",
                "{}",
                NOW,
                NOW));

        assertThat(relation.sourceNodeId()).isEqualTo(caller.id());
        assertThat(relation.targetNodeId()).isEqualTo(endpoint.id());
    }

    @Test
    void databaseRejectsInvalidFactTypesAndRepeatedCommitProcessing() {
        Scenario scenario = scenario("integrity");

        assertThatThrownBy(() -> jdbc.sql("""
                                INSERT INTO architecture_node (
                                    id, service_id, node_type, stable_key, display_name
                                )
                                VALUES (:id, :serviceId, 'NOT_A_NODE', 'bad', 'bad')
                                """)
                .param("id", UUID.randomUUID())
                .param("serviceId", scenario.serviceId())
                .update())
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThatThrownBy(() -> jdbc.sql("""
                                INSERT INTO indexed_commit (
                                    id, service_id, repository_id, branch_id, commit_id,
                                    commit_sha, status, completed_at
                                )
                                VALUES (
                                    :id, :serviceId, :repositoryId, :branchId, :commitId,
                                    :sha, 'SUCCEEDED', :completedAt
                                )
                                """)
                .param("id", UUID.randomUUID())
                .param("serviceId", scenario.serviceId())
                .param("repositoryId", scenario.repositoryId())
                .param("branchId", scenario.branchId())
                .param("commitId", scenario.first().commitId())
                .param("sha", scenario.first().commitSha())
                .param("completedAt", DB_NOW)
                .update())
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void retiresOneEvidenceSourceWithoutRemovingAMultiSourceRelation() {
        Scenario scenario = scenario("multi-source");
        ArchitectureNode source = repository.upsertNode(node(scenario.serviceId(), "caller"));
        ArchitectureNode target = repository.upsertNode(node(scenario.serviceId(), "callee"));
        ArchitectureRelation relation = repository.upsertRelation(new ArchitectureRelation(
                UUID.randomUUID(),
                scenario.serviceId(),
                source.id(),
                target.id(),
                RelationType.CALLS_HTTP,
                "caller->callee",
                "{\"protocol\":\"HTTP\"}",
                NOW,
                NOW));

        Evidence sourceSupport = evidence(scenario.second(), scenario, "1", 10);
        Evidence targetSupport = evidence(scenario.second(), scenario, "2", 20);
        repository.upsertNodeWithEvidence(source, sourceSupport);
        repository.upsertNodeWithEvidence(target, targetSupport);

        Evidence firstRelationEvidence = repository.attachRelationEvidence(
                relation.id(), evidence(scenario.first(), scenario, "3", 30));
        repository.attachRelationEvidence(
                relation.id(), evidence(scenario.second(), scenario, "4", 40));

        UUID sessionId = UUID.randomUUID();
        UUID messageId = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO chat_session (id, service_id, title)
                        VALUES (:id, :serviceId, 'Audit test')
                        """)
                .param("id", sessionId)
                .param("serviceId", scenario.serviceId())
                .update();
        jdbc.sql("""
                        INSERT INTO chat_message (
                            id, session_id, sequence_no, role, content,
                            response_mode, delivery_status
                        )
                        VALUES (
                            :id, :sessionId, 0, 'ASSISTANT', 'Grounded answer',
                            'DIRECT', 'ANSWERED'
                        )
                        """)
                .param("id", messageId)
                .param("sessionId", sessionId)
                .update();
        jdbc.sql("""
                        INSERT INTO chat_message_evidence (
                            message_id, evidence_id, citation_rank
                        )
                        VALUES (:messageId, :evidenceId, 1)
                        """)
                .param("messageId", messageId)
                .param("evidenceId", firstRelationEvidence.id())
                .update();

        assertThat(repository.findActiveEvidenceForRelation(relation.id())).hasSize(2);
        assertThat(repository.isRelationSupported(relation.id())).isTrue();

        repository.retireFileKnowledge(scenario.first().fileId(), NOW.plusSeconds(60));

        assertThat(repository.findActiveEvidenceForRelation(relation.id()))
                .extracting(Evidence::indexedFileId)
                .containsExactly(scenario.second().fileId());
        assertThat(repository.isRelationSupported(relation.id())).isTrue();
        assertThat(jdbc.sql("""
                                SELECT COUNT(*)
                                FROM chat_message_evidence
                                WHERE message_id = :messageId
                                """)
                        .param("messageId", messageId)
                        .query(Integer.class)
                        .single())
                .isOne();

        repository.retireFileKnowledge(scenario.second().fileId(), NOW.plusSeconds(120));

        assertThat(repository.findActiveEvidenceForRelation(relation.id())).isEmpty();
        assertThat(repository.isRelationSupported(relation.id())).isFalse();
    }

    @Test
    void persistsEachNodeAttributeObservationAtomicallyWithItsEvidence() {
        Scenario scenario = scenario("node-observation");
        var first = repository.upsertNodeWithEvidence(new ArchitectureNode(
                UUID.randomUUID(),
                scenario.serviceId(),
                NodeType.DATABASE_TABLE,
                "database-table:UNRESOLVED:::resource",
                "resource",
                "{\"definition\":{\"source\":\"JPA_ENTITY\"}}",
                NOW,
                NOW),
                evidence(scenario.first(), scenario, "5", 50));
        var second = repository.upsertNodeWithEvidence(new ArchitectureNode(
                UUID.randomUUID(),
                scenario.serviceId(),
                NodeType.DATABASE_TABLE,
                first.node().stableKey(),
                "resource",
                "{\"definition\":{\"source\":\"SQL_DDL\"}}",
                NOW.plusSeconds(1),
                NOW.plusSeconds(1)),
                evidence(scenario.second(), scenario, "6", 60));

        assertThat(second.node().id()).isEqualTo(first.node().id());
        assertThat(jdbc.sql("""
                                SELECT attributes #>> '{definition,source}'
                                FROM architecture_node
                                WHERE id = :nodeId
                                """)
                        .param("nodeId", second.node().id())
                        .query(String.class)
                        .single())
                .isEqualTo("SQL_DDL");
        assertThat(jdbc.sql("""
                                SELECT observed_attributes #>> '{definition,source}'
                                FROM architecture_node_evidence
                                WHERE node_id = :nodeId
                                  AND evidence_id = :evidenceId
                                """)
                        .param("nodeId", first.node().id())
                        .param("evidenceId", first.evidence().id())
                        .query(String.class)
                        .single())
                .isEqualTo("JPA_ENTITY");
        assertThat(jdbc.sql("""
                                SELECT observed_attributes #>> '{definition,source}'
                                FROM architecture_node_evidence
                                WHERE node_id = :nodeId
                                  AND evidence_id = :evidenceId
                                """)
                        .param("nodeId", second.node().id())
                        .param("evidenceId", second.evidence().id())
                        .query(String.class)
                        .single())
                .isEqualTo("SQL_DDL");
    }

    @Test
    void rollsBackTheNodeWhenItsEvidenceCannotBePersisted() {
        Scenario nodeScenario = scenario("atomic-node");
        Scenario foreignFileScenario = scenario("atomic-foreign-file");
        String stableKey = "database-table:UNRESOLVED:::rollback_resource";
        ArchitectureNode observation = new ArchitectureNode(
                UUID.randomUUID(),
                nodeScenario.serviceId(),
                NodeType.DATABASE_TABLE,
                stableKey,
                "rollback_resource",
                "{\"definition\":{\"source\":\"JPA_ENTITY\"}}",
                NOW,
                NOW);
        Evidence invalidEvidence = new Evidence(
                UUID.randomUUID(),
                nodeScenario.serviceId(),
                foreignFileScenario.first().fileId(),
                foreignFileScenario.repositoryId(),
                foreignFileScenario.first().path(),
                1,
                3,
                foreignFileScenario.first().commitSha(),
                "integration-analyzer",
                "1.0.0",
                new BigDecimal("0.9500"),
                "7".repeat(64),
                null,
                NOW);

        assertThatThrownBy(() -> repository.upsertNodeWithEvidence(
                        observation, invalidEvidence))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThat(jdbc.sql("""
                                SELECT COUNT(*)
                                FROM architecture_node
                                WHERE service_id = :serviceId
                                  AND stable_key = :stableKey
                                """)
                        .param("serviceId", nodeScenario.serviceId())
                        .param("stableKey", stableKey)
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM evidence WHERE id = :evidenceId")
                        .param("evidenceId", invalidEvidence.id())
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    void searchesCodeTextAndTransitionsProviderNeutralEmbeddingMetadata() {
        Scenario scenario = scenario("search");
        CodeChunk chunk = repository.save(new CodeChunk(
                UUID.randomUUID(),
                scenario.serviceId(),
                scenario.first().fileId(),
                "ResourceClient#send",
                0,
                12,
                28,
                "class ResourceClient { void sendResource() {} }",
                "ResourceClient sendResource outbound HTTP",
                "5".repeat(64),
                "java-parser",
                "1.0.0",
                "1.0.0",
                null,
                NOW,
                NOW));

        assertThat(repository.searchText(scenario.serviceId(), "ResourceClient", 10)).isEmpty();

        EmbeddingLifecycle embedding = repository.saveEmbeddingLifecycle(new EmbeddingLifecycle(
                UUID.randomUUID(),
                chunk.id(),
                EmbeddingProperties.APPROVED_MODEL,
                EmbeddingStatus.PENDING,
                chunk.contentHash(),
                0,
                NOW,
                null,
                null,
                null,
                null,
                NOW,
                NOW));

        assertThat(repository.transitionEmbedding(
                        embedding.id(),
                        EmbeddingStatus.PENDING,
                        EmbeddingStatus.READY,
                        NOW.plusSeconds(10),
                        null,
                        unitVector()))
                .isTrue();
        assertThat(jdbc.sql("SELECT status FROM chunk_embedding WHERE id = :id")
                        .param("id", embedding.id())
                        .query(String.class)
                .single())
                .isEqualTo("READY");
        assertThat(repository.searchText(scenario.serviceId(), "ResourceClient", 10))
                .extracting(CodeChunk::id)
                .contains(chunk.id());

        repository.retireFileKnowledge(scenario.first().fileId(), NOW.plusSeconds(20));

        assertThat(repository.searchText(scenario.serviceId(), "ResourceClient", 10)).isEmpty();
        assertThat(jdbc.sql("SELECT status FROM chunk_embedding WHERE id = :id")
                        .param("id", embedding.id())
                        .query(String.class)
                        .single())
                .isEqualTo("DELETED");
    }

    private ArchitectureNode node(UUID serviceId, String key) {
        return new ArchitectureNode(
                UUID.randomUUID(),
                serviceId,
                NodeType.CODE_SYMBOL,
                key,
                key,
                "{}",
                NOW,
                NOW);
    }

    private static float[] unitVector() {
        float[] vector = new float[EmbeddingProperties.APPROVED_DIMENSIONS];
        vector[0] = 1;
        return vector;
    }

    private Evidence evidence(
            IndexedFile file, Scenario scenario, String fingerprintCharacter, int startLine) {
        return new Evidence(
                UUID.randomUUID(),
                scenario.serviceId(),
                file.fileId(),
                scenario.repositoryId(),
                file.path(),
                startLine,
                startLine + 2,
                file.commitSha(),
                "integration-analyzer",
                "1.0.0",
                new BigDecimal("0.9500"),
                fingerprintCharacter.repeat(64),
                null,
                NOW);
    }

    private Scenario scenario(String key) {
        UUID serviceId = insertService(key);
        UUID repositoryId = UUID.randomUUID();
        UUID branchId = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO source_repository (
                            id, service_id, stable_key, display_name,
                            provider, remote_uri, default_branch
                        )
                        VALUES (
                            :id, :serviceId, :stableKey, :displayName,
                            'GITLAB', :remoteUri, 'main'
                        )
                        """)
                .param("id", repositoryId)
                .param("serviceId", serviceId)
                .param("stableKey", key + "-repo")
                .param("displayName", key + " repository")
                .param("remoteUri", "https://gitlab.example/" + key + ".git")
                .update();
        jdbc.sql("""
                        INSERT INTO repository_branch (id, repository_id, name)
                        VALUES (:id, :repositoryId, 'main')
                        """)
                .param("id", branchId)
                .param("repositoryId", repositoryId)
                .update();

        IndexedFile first = insertFile(serviceId, repositoryId, branchId, "a", "First.java");
        IndexedFile second = insertFile(serviceId, repositoryId, branchId, "b", "Second.java");
        return new Scenario(serviceId, repositoryId, branchId, first, second);
    }

    private UUID insertService(String key) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO registered_service (id, stable_key, display_name)
                        VALUES (:id, :stableKey, :displayName)
                        """)
                .param("id", id)
                .param("stableKey", key + "-" + id)
                .param("displayName", key)
                .update();
        return id;
    }

    private IndexedFile insertFile(
            UUID serviceId,
            UUID repositoryId,
            UUID branchId,
            String shaCharacter,
            String path) {
        UUID commitId = UUID.randomUUID();
        UUID indexedCommitId = UUID.randomUUID();
        UUID fileId = UUID.randomUUID();
        String commitSha = shaCharacter.repeat(40);
        jdbc.sql("""
                        INSERT INTO repository_commit (
                            id, repository_id, commit_sha, committed_at
                        )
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
                        )
                        VALUES (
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
                        )
                        VALUES (
                            :id, :indexedCommitId, :serviceId, :repositoryId, :commitSha,
                            :path, :contentHash, 'java', 'INDEXED', '1.0.0', :indexedAt
                        )
                        """)
                .param("id", fileId)
                .param("indexedCommitId", indexedCommitId)
                .param("serviceId", serviceId)
                .param("repositoryId", repositoryId)
                .param("commitSha", commitSha)
                .param("path", "src/main/java/" + path)
                .param("contentHash", shaCharacter.repeat(64))
                .param("indexedAt", DB_NOW)
                .update();
        return new IndexedFile(fileId, commitId, commitSha, "src/main/java/" + path);
    }

    private record IndexedFile(UUID fileId, UUID commitId, String commitSha, String path) {}

    private record Scenario(
            UUID serviceId,
            UUID repositoryId,
            UUID branchId,
            IndexedFile first,
            IndexedFile second) {}
}
