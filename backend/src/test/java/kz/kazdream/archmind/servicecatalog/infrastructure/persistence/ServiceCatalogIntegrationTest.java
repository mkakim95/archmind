package kz.kazdream.archmind.servicecatalog.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import kz.kazdream.archmind.indexing.application.port.out.IndexingJobRepository;
import kz.kazdream.archmind.indexing.domain.IndexingJob;
import kz.kazdream.archmind.indexing.domain.IndexingJobRequest;
import kz.kazdream.archmind.indexing.domain.IndexingJobStatus;
import kz.kazdream.archmind.indexing.domain.IndexingJobType;
import kz.kazdream.archmind.indexing.domain.IndexingTrigger;
import kz.kazdream.archmind.knowledge.domain.ArchitectureNode;
import kz.kazdream.archmind.knowledge.domain.ArchitectureRelation;
import kz.kazdream.archmind.knowledge.domain.CodeChunk;
import kz.kazdream.archmind.knowledge.domain.EmbeddingLifecycle;
import kz.kazdream.archmind.knowledge.domain.EmbeddingStatus;
import kz.kazdream.archmind.knowledge.domain.Evidence;
import kz.kazdream.archmind.knowledge.domain.NodeType;
import kz.kazdream.archmind.knowledge.domain.RelationType;
import kz.kazdream.archmind.knowledge.infrastructure.persistence.JdbcKnowledgeRepository;
import kz.kazdream.archmind.llm.EmbeddingProperties;
import kz.kazdream.archmind.servicecatalog.application.CatalogConflictException;
import kz.kazdream.archmind.servicecatalog.application.CatalogGroupNotFoundException;
import kz.kazdream.archmind.servicecatalog.application.RegisterServiceCommand;
import kz.kazdream.archmind.servicecatalog.application.SaveGroupCommand;
import kz.kazdream.archmind.servicecatalog.application.ServiceCatalogView;
import kz.kazdream.archmind.servicecatalog.application.ServiceGroupView;
import kz.kazdream.archmind.servicecatalog.application.UpdateServiceCommand;
import kz.kazdream.archmind.servicecatalog.application.port.in.CatalogIndexingStatusPort;
import kz.kazdream.archmind.servicecatalog.application.port.in.CatalogIndexingStatusPort.IndexingStatusUpdate;
import kz.kazdream.archmind.servicecatalog.application.port.in.CatalogFrontierUpdateOutcome;
import kz.kazdream.archmind.servicecatalog.application.port.in.CatalogLookup;
import kz.kazdream.archmind.servicecatalog.application.port.in.ServiceCatalogUseCase;
import kz.kazdream.archmind.servicecatalog.application.port.in.ServiceGroupUseCase;
import kz.kazdream.archmind.servicecatalog.application.port.out.SourceRepositoryValidationPort;
import kz.kazdream.archmind.support.AcceptingSourceValidation;
import kz.kazdream.archmind.servicecatalog.application.port.out.ServiceCatalogRepository;
import kz.kazdream.archmind.servicecatalog.domain.CatalogServiceConfiguration;
import kz.kazdream.archmind.source.domain.SourceProvider;
import kz.kazdream.archmind.servicecatalog.domain.IndexingStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import kz.kazdream.archmind.support.TestPostgresContainerFactory;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "archmind.indexing.poll-interval=1h")
@Testcontainers(disabledWithoutDocker = true)
@Import(ServiceCatalogIntegrationTest.SourceValidationStub.class)
class ServiceCatalogIntegrationTest {

    private static final String FIRST_SHA = "a".repeat(40);
    private static final Instant NOW = Instant.parse("2026-07-22T05:00:00Z");

    @Container
    static final PostgreSQLContainer<?> POSTGRES = TestPostgresContainerFactory.create();

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    ServiceCatalogUseCase catalog;

    @Autowired
    ServiceGroupUseCase serviceGroups;

    @Autowired
    CatalogLookup lookup;

    @Autowired
    CatalogIndexingStatusPort indexingStatus;

    @Autowired
    IndexingJobRepository jobs;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JdbcKnowledgeRepository knowledge;

    @Autowired
    ServiceCatalogRepository catalogRepository;

    @Autowired
    TransactionTemplate transactions;

    @BeforeEach
    void clearCatalog() {
        jdbc.sql("TRUNCATE TABLE registered_service CASCADE").update();
        jdbc.sql("TRUNCATE TABLE service_group CASCADE").update();
    }

    @Test
    void persistsTwoServicesAndRoundTripsBranchAndActivationChanges() {
        ServiceCatalogView orders = catalog.register(command("Orders", 101, "main"));
        ServiceCatalogView source = catalog.register(command("Source", 102, "develop"));
        catalog.changeActivation(orders.id(), false);

        ServiceCatalogView updated = catalog.update(
                orders.id(),
                new UpdateServiceCommand(
                        "Orders",
                        "GITLAB",
                        "https://gitlab.example.com/team/orders.git",
                        101L,
                        "release/2.0",
                        null,
                        false));

        assertThat(catalog.list()).extracting(ServiceCatalogView::name)
                .containsExactly("Orders", "Source");
        assertThat(catalog.get(source.id()).indexedBranch()).isEqualTo("develop");
        assertThat(updated.indexedBranch()).isEqualTo("release/2.0");
        assertThat(updated.active()).isFalse();
        assertThat(updated.automaticIndexingAvailable()).isFalse();
        assertThat(lookup.findActiveService(SourceProvider.GITLAB, 101, "refs/heads/release/2.0")).isEmpty();
        assertThat(jdbc.sql("""
                                SELECT COUNT(*) FROM repository_branch
                                WHERE repository_id = (
                                    SELECT repository_id FROM service_catalog_entry WHERE service_id = :serviceId
                                ) AND status = 'RETIRED'
                                """)
                        .param("serviceId", orders.id())
                        .query(Integer.class)
                        .single())
                .isOne();

        ServiceCatalogView restored = catalog.update(
                orders.id(),
                new UpdateServiceCommand(
                        "Orders",
                        "GITLAB",
                        "https://gitlab.example.com/team/orders.git",
                        101L,
                        "main",
                        null,
                        true));
        assertThat(restored.indexedBranch()).isEqualTo("main");
        assertThat(lookup.findActiveService(SourceProvider.GITLAB, 101, "main")).isPresent();
    }

    @Test
    void rejectsDuplicateNamesAndProjectsWithoutPartialRecords() {
        catalog.register(command("Orders", 101, "main"));

        assertThatThrownBy(() -> catalog.register(command("  ORDERS  ", 102, "develop")))
                .isInstanceOf(CatalogConflictException.class)
                .extracting("code")
                .isEqualTo("DUPLICATE_SERVICE_NAME");
        assertThatThrownBy(() -> catalog.register(command("Source", 101, "develop")))
                .isInstanceOf(CatalogConflictException.class)
                .extracting("code")
                .isEqualTo("DUPLICATE_SOURCE_PROJECT");

        assertThat(catalog.list()).hasSize(1);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM registered_service")
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    @Test
    void indexingStatusUpdatesAreVisibleWithoutCatalogEditsManufacturingSuccess() {
        UUID serviceId = catalog.register(command("Orders", 101, "main")).id();
        IndexingJob first = accept(serviceId, FIRST_SHA, NOW);

        indexingStatus.record(update(first, IndexingStatus.RUNNING));
        assertThat(catalog.getIndexingStatus(serviceId).lastIndexedCommit()).isNull();
        assertThat(catalog.get(serviceId).lastIndexingStatus()).isEqualTo("RUNNING");

        indexingStatus.record(update(first, IndexingStatus.SUCCEEDED));
        catalog.update(
                serviceId,
                new UpdateServiceCommand(
                        "Orders API",
                        "GITLAB",
                        "https://gitlab.example.com/team/orders.git",
                        101L,
                        "main",
                        null,
                        true));
        IndexingJob failed = accept(serviceId, "c".repeat(40), NOW.plusSeconds(1));
        indexingStatus.record(update(failed, IndexingStatus.FAILED));

        ServiceCatalogView result = catalog.get(serviceId);
        assertThat(result.lastIndexedCommit()).isEqualTo(FIRST_SHA);
        assertThat(result.lastIndexingStatus()).isEqualTo("FAILED");
    }

    @Test
    void olderSuccessCannotRegressAnyCatalogFrontierFieldAfterANewerJobExists() {
        UUID serviceId = catalog.register(command("Orders", 101, "main")).id();
        IndexingJob first = accept(serviceId, FIRST_SHA, NOW);
        IndexingJob second = accept(serviceId, "b".repeat(40), NOW.plusSeconds(1));

        assertThat(indexingStatus.record(update(second, IndexingStatus.PENDING)))
                .isEqualTo(CatalogFrontierUpdateOutcome.APPLIED_TO_FRONTIER);
        assertThat(indexingStatus.record(update(first, IndexingStatus.SUCCEEDED)))
                .isEqualTo(CatalogFrontierUpdateOutcome.IGNORED_AS_STALE);

        var status = catalog.getIndexingStatus(serviceId);
        assertThat(status.lastIndexedCommit()).isNull();
        assertThat(status.lastIndexingStatus()).isEqualTo("PENDING");
    }

    @Test
    void changingAProjectPreservesAndCanRestoreRepositoryHistory() {
        ServiceCatalogView registered = catalog.register(command("Orders", 101, "main"));
        catalog.changeActivation(registered.id(), false);

        ServiceCatalogView changed = catalog.update(
                registered.id(),
                new UpdateServiceCommand(
                        "Orders",
                        "GITLAB",
                        "https://gitlab.example.com/team/orders-v2.git",
                        202L,
                        "develop",
                        null,
                        false));
        ServiceCatalogView restored = catalog.update(
                registered.id(),
                new UpdateServiceCommand(
                        "Orders",
                        "GITLAB",
                        "https://gitlab.example.com/team/orders.git",
                        101L,
                        "main",
                        null,
                        false));

        assertThat(changed.lastIndexingStatus()).isEqualTo("NOT_INDEXED");
        assertThat(restored.providerProjectId()).isEqualTo(101);
        assertThat(restored.indexedBranch()).isEqualTo("main");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM source_repository WHERE service_id = :serviceId")
                        .param("serviceId", registered.id())
                        .query(Integer.class)
                        .single())
                .isEqualTo(2);
    }

    @Test
    void changingAProjectRetiresAllKnowledgeFromThePreviousRepository() {
        ServiceCatalogView registered = catalog.register(command("Orders", 101, "main"));
        CatalogSource source = currentSource(registered.id());
        IndexedSource indexed = insertIndexedFile(registered.id(), source);
        ArchitectureNode node = knowledge.upsertNode(new ArchitectureNode(
                UUID.randomUUID(),
                registered.id(),
                NodeType.CODE_SYMBOL,
                "orders:OldController",
                "OldController",
                "{}",
                NOW,
                NOW));
        Evidence evidence = knowledge.upsertNodeWithEvidence(node, new Evidence(
                UUID.randomUUID(),
                registered.id(),
                indexed.fileId(),
                source.repositoryId(),
                indexed.path(),
                1,
                3,
                FIRST_SHA,
                "catalog-switch-test",
                "1.0.0",
                new BigDecimal("0.9500"),
                "e".repeat(64),
                null,
                NOW)).evidence();
        UUID sessionId = UUID.randomUUID();
        UUID messageId = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO chat_session (id, service_id, title)
                        VALUES (:id, :serviceId, 'Repository switch audit')
                        """)
                .param("id", sessionId)
                .param("serviceId", registered.id())
                .update();
        jdbc.sql("""
                        INSERT INTO chat_message (
                            id, session_id, sequence_no, role, content,
                            response_mode, delivery_status
                        ) VALUES (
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
                        ) VALUES (:messageId, :evidenceId, 1)
                        """)
                .param("messageId", messageId)
                .param("evidenceId", evidence.id())
                .update();
        CodeChunk chunk = knowledge.save(new CodeChunk(
                UUID.randomUUID(),
                registered.id(),
                indexed.fileId(),
                "orders:OldController#chunk-0",
                0,
                1,
                3,
                "class OldController {}",
                "OldController",
                "c".repeat(64),
                "java-parser",
                "1.0.0",
                "1.0.0",
                null,
                NOW,
                NOW));
        EmbeddingLifecycle embedding = knowledge.saveEmbeddingLifecycle(new EmbeddingLifecycle(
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
        assertThat(knowledge.transitionEmbedding(
                        embedding.id(),
                        EmbeddingStatus.PENDING,
                        EmbeddingStatus.READY,
                        NOW.plusSeconds(1),
                        null,
                        unitVector()))
                .isTrue();
        jdbc.sql("""
                        UPDATE service_catalog_entry
                        SET last_indexed_commit = :commitSha,
                            last_indexing_status = 'SUCCEEDED'
                        WHERE service_id = :serviceId
                        """)
                .param("commitSha", FIRST_SHA)
                .param("serviceId", registered.id())
                .update();

        assertThat(jdbc.sql("SELECT COUNT(*) FROM supported_architecture_node WHERE id = :id")
                        .param("id", node.id())
                        .query(Integer.class)
                        .single())
                .isOne();

        catalog.changeActivation(registered.id(), false);

        ServiceCatalogView changed = catalog.update(
                registered.id(),
                new UpdateServiceCommand(
                        "Orders",
                        "GITLAB",
                        "https://gitlab.example.com/team/orders-v2.git",
                        202L,
                        "main",
                        null,
                        false));

        assertThat(changed.lastIndexingStatus()).isEqualTo("NOT_INDEXED");
        assertThat(changed.lastIndexedCommit()).isNull();
        assertThat(jdbc.sql("SELECT status FROM indexed_file WHERE id = :id")
                        .param("id", indexed.fileId())
                        .query(String.class)
                        .single())
                .isEqualTo("RETIRED");
        assertThat(jdbc.sql("SELECT retired_at IS NOT NULL FROM evidence WHERE indexed_file_id = :id")
                        .param("id", indexed.fileId())
                        .query(Boolean.class)
                        .single())
                .isTrue();
        assertThat(jdbc.sql("SELECT retired_at IS NOT NULL FROM code_chunk WHERE id = :id")
                        .param("id", chunk.id())
                        .query(Boolean.class)
                        .single())
                .isTrue();
        assertThat(jdbc.sql("SELECT status FROM chunk_embedding WHERE id = :id")
                        .param("id", embedding.id())
                        .query(String.class)
                        .single())
                .isEqualTo("DELETED");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM supported_architecture_node WHERE id = :id")
                        .param("id", node.id())
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM active_evidence WHERE repository_id = :id")
                        .param("id", source.repositoryId())
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("""
                                SELECT COUNT(*)
                                FROM active_code_chunk chunk
                                JOIN indexed_file file ON file.id = chunk.indexed_file_id
                                WHERE file.repository_id = :id
                                """)
                        .param("id", source.repositoryId())
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM chat_message_evidence WHERE message_id = :id")
                        .param("id", messageId)
                        .query(Integer.class)
                        .single())
                .isOne();
        assertThat(jdbc.sql("SELECT status FROM source_repository WHERE id = :id")
                        .param("id", source.repositoryId())
                        .query(String.class)
                        .single())
                .isEqualTo("DISABLED");
    }

    @Test
    void removingAServicePurgesItsProvenanceAndCrossServiceReferences() {
        ServiceCatalogView registered = catalog.register(command("Orders", 101, "main"));
        ServiceCatalogView peer = catalog.register(command("Source", 102, "main"));
        CatalogSource source = currentSource(registered.id());
        IndexedSource indexed = insertIndexedFile(registered.id(), source);
        ArchitectureNode target = knowledge.upsertNode(new ArchitectureNode(
                UUID.randomUUID(),
                registered.id(),
                NodeType.API_ENDPOINT,
                "GET /api/resources/{id}",
                "Get resource",
                "{\"method\":\"GET\",\"path\":\"/api/resources/{id}\"}",
                NOW,
                NOW));
        ArchitectureNode caller = knowledge.upsertNode(new ArchitectureNode(
                UUID.randomUUID(),
                peer.id(),
                NodeType.SERVICE,
                "source-service",
                "Source service",
                "{}",
                NOW,
                NOW));
        ArchitectureRelation relation = knowledge.upsertRelation(new ArchitectureRelation(
                UUID.randomUUID(),
                peer.id(),
                caller.id(),
                target.id(),
                RelationType.CALLS_HTTP,
                "source-service->GET /api/resources/{id}",
                "{}",
                NOW,
                NOW));
        Evidence evidence = knowledge.upsertNodeWithEvidence(target, new Evidence(
                UUID.randomUUID(),
                registered.id(),
                indexed.fileId(),
                source.repositoryId(),
                indexed.path(),
                1,
                3,
                FIRST_SHA,
                "service-removal-test",
                "1.0.0",
                new BigDecimal("0.9500"),
                "e".repeat(64),
                null,
                NOW)).evidence();
        CodeChunk chunk = knowledge.save(new CodeChunk(
                UUID.randomUUID(),
                registered.id(),
                indexed.fileId(),
                "resources:get-by-id#chunk-0",
                0,
                1,
                3,
                "class ResourceController {}",
                "ResourceController",
                "c".repeat(64),
                "java-parser",
                "1.0.0",
                "1.0.0",
                null,
                NOW,
                NOW));
        EmbeddingLifecycle embedding = knowledge.saveEmbeddingLifecycle(new EmbeddingLifecycle(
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
        UUID sharedSessionId = UUID.randomUUID();
        UUID sharedMessageId = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO chat_session (id, service_id, title)
                        VALUES (:id, :serviceId, 'Shared architecture review')
                        """)
                .param("id", sharedSessionId)
                .param("serviceId", peer.id())
                .update();
        jdbc.sql("""
                        INSERT INTO chat_session_service (session_id, service_id)
                        VALUES (:sessionId, :peerId), (:sessionId, :removedId)
                        """)
                .param("sessionId", sharedSessionId)
                .param("peerId", peer.id())
                .param("removedId", registered.id())
                .update();
        jdbc.sql("""
                        INSERT INTO chat_message (
                            id, session_id, sequence_no, role, content,
                            response_mode, delivery_status
                        ) VALUES (
                            :id, :sessionId, 0, 'ASSISTANT', 'Grounded shared-service answer',
                            'DIRECT', 'ANSWERED'
                        )
                        """)
                .param("id", sharedMessageId)
                .param("sessionId", sharedSessionId)
                .update();
        jdbc.sql("""
                        INSERT INTO chat_message_service (message_id, service_id)
                        VALUES (:messageId, :peerId), (:messageId, :removedId)
                        """)
                .param("messageId", sharedMessageId)
                .param("peerId", peer.id())
                .param("removedId", registered.id())
                .update();
        jdbc.sql("""
                        INSERT INTO chat_message_evidence (
                            message_id, evidence_id, citation_rank
                        ) VALUES (:messageId, :evidenceId, 1)
                        """)
                .param("messageId", sharedMessageId)
                .param("evidenceId", evidence.id())
                .update();

        catalog.remove(registered.id());

        assertThat(catalog.list()).extracting(ServiceCatalogView::id).containsExactly(peer.id());
        assertThat(catalogRepository.findById(registered.id())).isEmpty();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM source_repository WHERE service_id = :serviceId")
                        .param("serviceId", registered.id())
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM indexed_file WHERE service_id = :serviceId")
                        .param("serviceId", registered.id())
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM evidence WHERE service_id = :serviceId")
                        .param("serviceId", registered.id())
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM code_chunk WHERE service_id = :serviceId")
                        .param("serviceId", registered.id())
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM chunk_embedding WHERE id = :id")
                        .param("id", embedding.id())
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM architecture_relation WHERE id = :id")
                        .param("id", relation.id())
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM chat_session WHERE id = :id")
                        .param("id", sharedSessionId)
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    void removingAServiceRollsBackChatPurgeWhenCatalogDeletionFails() {
        ServiceCatalogView registered = catalog.register(command("Orders", 101, "main"));
        UUID sessionId = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO chat_session (id, service_id, title)
                        VALUES (:id, :serviceId, 'Removal rollback audit')
                        """)
                .param("id", sessionId)
                .param("serviceId", registered.id())
                .update();
        installFailureTrigger(
                "fail_registered_service_delete",
                "registered_service",
                "DELETE",
                "forced registered service delete failure");

        try {
            assertThatThrownBy(() -> catalog.remove(registered.id()))
                    .hasRootCauseInstanceOf(SQLException.class)
                    .hasStackTraceContaining("forced registered service delete failure");
        } finally {
            dropFailureTrigger("fail_registered_service_delete", "registered_service");
        }

        assertThat(catalogRepository.findById(registered.id())).isPresent();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM chat_session WHERE id = :id")
                        .param("id", sessionId)
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    @Test
    void changingRepositoryUrlCreatesANewSourceAndKeepsHistoricalCitationBaseUrl() {
        ServiceCatalogView registered = catalog.register(command("Orders", 101, "main"));
        CatalogSource originalSource = currentSource(registered.id());
        IndexedSource indexed = insertIndexedFile(registered.id(), originalSource);
        ArchitectureNode node = knowledge.upsertNode(new ArchitectureNode(
                UUID.randomUUID(),
                registered.id(),
                NodeType.CODE_SYMBOL,
                "orders:HistoricalController",
                "HistoricalController",
                "{}",
                NOW,
                NOW));
        Evidence evidence = knowledge.upsertNodeWithEvidence(node, new Evidence(
                UUID.randomUUID(),
                registered.id(),
                indexed.fileId(),
                originalSource.repositoryId(),
                indexed.path(),
                1,
                3,
                FIRST_SHA,
                "catalog-url-switch-test",
                "1.0.0",
                new BigDecimal("0.9500"),
                "d".repeat(64),
                null,
                NOW)).evidence();
        UUID messageId = insertHistoricalCitation(registered.id(), evidence.id());
        jdbc.sql("""
                        UPDATE repository_branch
                        SET head_commit_sha = :commitSha
                        WHERE id = :branchId
                        """)
                .param("commitSha", FIRST_SHA)
                .param("branchId", originalSource.branchId())
                .update();
        jdbc.sql("""
                        UPDATE service_catalog_entry
                        SET last_indexed_commit = :commitSha,
                            last_indexing_status = 'SUCCEEDED'
                        WHERE service_id = :serviceId
                        """)
                .param("commitSha", FIRST_SHA)
                .param("serviceId", registered.id())
                .update();
        catalog.changeActivation(registered.id(), false);

        String replacementUrl = "https://gitlab.example.com/renamed/orders.git";
        ServiceCatalogView changed = catalog.update(
                registered.id(),
                new UpdateServiceCommand(
                        "Orders",
                        "GITLAB",
                        replacementUrl,
                        101L,
                        "main",
                        null,
                        false));
        CatalogSource replacementSource = currentSource(registered.id());

        assertThat(replacementSource.repositoryId()).isNotEqualTo(originalSource.repositoryId());
        assertThat(changed.lastIndexedCommit()).isNull();
        assertThat(changed.lastIndexingStatus()).isEqualTo("NOT_INDEXED");
        assertThat(jdbc.sql("SELECT head_commit_sha FROM repository_branch WHERE id = :id")
                        .param("id", replacementSource.branchId())
                        .query(String.class)
                        .optional())
                .isEmpty();
        assertThat(jdbc.sql("SELECT status FROM indexed_file WHERE id = :id")
                        .param("id", indexed.fileId())
                        .query(String.class)
                        .single())
                .isEqualTo("RETIRED");
        assertThat(jdbc.sql("""
                                SELECT repository.remote_uri
                                FROM chat_message_evidence citation
                                JOIN evidence ON evidence.id = citation.evidence_id
                                JOIN source_repository repository
                                  ON repository.id = evidence.repository_id
                                WHERE citation.message_id = :messageId
                                """)
                        .param("messageId", messageId)
                        .query(String.class)
                        .single())
                .isEqualTo("https://gitlab.example.com/team/orders.git");
        assertThat(jdbc.sql("SELECT remote_uri FROM source_repository WHERE id = :id")
                        .param("id", replacementSource.repositoryId())
                        .query(String.class)
                        .single())
                .isEqualTo(replacementUrl);
    }

    @Test
    void repositoryLockRejectsASourceChangeIfTheServiceWasConcurrentlyActivated() {
        ServiceCatalogView registered = catalog.register(command("Orders", 101, "main"));
        CatalogServiceConfiguration active = catalogRepository.findById(registered.id()).orElseThrow();
        CatalogServiceConfiguration staleInactive = active.changeActivation(false, NOW.plusSeconds(1));
        CatalogServiceConfiguration sourceChange = staleInactive.reconfigure(
                staleInactive.name(),
                staleInactive.provider().name(),
                staleInactive.repositoryUrl(),
                staleInactive.providerProjectId(),
                "release",
                null,
                false,
                NOW.plusSeconds(2));

        assertThatThrownBy(() -> transactions.executeWithoutResult(
                        ignored -> {
                            catalogRepository.lockForUpdate(staleInactive, true);
                            catalogRepository.update(staleInactive, sourceChange);
                        }))
                .isInstanceOf(CatalogConflictException.class)
                .extracting("code")
                .isEqualTo("SOURCE_CHANGE_REQUIRES_DEACTIVATION");

        assertThat(catalog.get(registered.id()).indexedBranch()).isEqualTo("main");
        assertThat(catalog.get(registered.id()).active()).isTrue();
    }

    @Test
    void repositoryLockBlocksConcurrentCatalogUpdates() throws Exception {
        ServiceCatalogView registered = catalog.register(command("Orders", 101, "main"));
        CatalogServiceConfiguration configuration =
                catalogRepository.findById(registered.id()).orElseThrow();
        CountDownLatch lockAcquired = new CountDownLatch(1);
        CountDownLatch releaseLock = new CountDownLatch(1);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        Future<?> lockHolder = executor.submit(() -> transactions.executeWithoutResult(ignored -> {
            catalogRepository.lockForUpdate(configuration, false);
            lockAcquired.countDown();
            await(releaseLock);
        }));

        try {
            assertThat(lockAcquired.await(5, TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(() -> transactions.executeWithoutResult(ignored -> {
                        jdbc.sql("SET LOCAL lock_timeout = '250ms'").update();
                        catalogRepository.lockForUpdate(configuration, false);
                    }))
                    .hasRootCauseInstanceOf(SQLException.class)
                    .hasStackTraceContaining("lock timeout");
        } finally {
            releaseLock.countDown();
            try {
                lockHolder.get(5, TimeUnit.SECONDS);
            } finally {
                executor.shutdownNow();
            }
        }
    }

    @Test
    void sourceReconfigurationRollsBackLifecycleChangesWhenCatalogUpdateFails() {
        ServiceCatalogView registered = catalog.register(command("Orders", 101, "main"));
        CatalogSource source = currentSource(registered.id());
        IndexedSource indexed = insertIndexedFile(registered.id(), source);
        CodeChunk chunk = knowledge.save(new CodeChunk(
                UUID.randomUUID(),
                registered.id(),
                indexed.fileId(),
                "rollback:ResourceController#chunk-0",
                0,
                1,
                3,
                "class ResourceController {}",
                "ResourceController",
                "c".repeat(64),
                "java-parser",
                "1.0.0",
                "1.0.0",
                null,
                NOW,
                NOW));
        IndexingJob queued = accept(registered.id(), "b".repeat(40), NOW.plusSeconds(1));
        catalog.changeActivation(registered.id(), false);
        installFailureTrigger(
                "fail_service_catalog_update",
                "service_catalog_entry",
                "UPDATE",
                "forced service catalog update failure");

        try {
            assertThatThrownBy(() -> catalog.update(
                            registered.id(),
                            new UpdateServiceCommand(
                                    "Orders",
                                    "GITLAB",
                                    "https://gitlab.example.com/team/orders.git",
                                    101L,
                                    "release",
                                    null,
                                    false)))
                    .hasRootCauseInstanceOf(SQLException.class)
                    .hasStackTraceContaining("forced service catalog update failure");
        } finally {
            dropFailureTrigger("fail_service_catalog_update", "service_catalog_entry");
        }

        assertThat(jobs.findById(queued.id()).orElseThrow().status())
                .isEqualTo(IndexingJobStatus.ACCEPTED);
        assertThat(jdbc.sql("SELECT status FROM indexed_file WHERE id = :id")
                        .param("id", indexed.fileId())
                        .query(String.class)
                        .single())
                .isEqualTo("INDEXED");
        assertThat(jdbc.sql("SELECT retired_at IS NULL FROM code_chunk WHERE id = :id")
                        .param("id", chunk.id())
                        .query(Boolean.class)
                        .single())
                .isTrue();
        assertThat(currentSource(registered.id())).isEqualTo(source);
        assertThat(catalog.get(registered.id()).indexedBranch()).isEqualTo("main");
    }

    @Test
    void branchSwitchSupersedesQueuedWorkAndClearsAReactivatedFrontier() {
        ServiceCatalogView registered = catalog.register(command("Orders", 101, "main"));
        CatalogSource originalSource = currentSource(registered.id());
        IndexedSource indexed = insertIndexedFile(registered.id(), originalSource);
        jdbc.sql("""
                        UPDATE repository_branch
                        SET head_commit_sha = :commitSha
                        WHERE id = (
                            SELECT indexed_branch_id
                            FROM service_catalog_entry
                            WHERE service_id = :serviceId
                        )
                        """)
                .param("commitSha", FIRST_SHA)
                .param("serviceId", registered.id())
                .update();
        IndexingJob queued = accept(registered.id(), "b".repeat(40), NOW);
        catalog.changeActivation(registered.id(), false);

        catalog.update(
                registered.id(),
                new UpdateServiceCommand(
                        "Orders",
                        "GITLAB",
                        "https://gitlab.example.com/team/orders.git",
                        101L,
                        "release",
                        null,
                        false));

        assertThat(jobs.findById(queued.id()).orElseThrow().status())
                .isEqualTo(IndexingJobStatus.SUPERSEDED);
        assertThat(jdbc.sql("SELECT status FROM indexed_file WHERE id = :id")
                        .param("id", indexed.fileId())
                        .query(String.class)
                        .single())
                .isEqualTo("RETIRED");
        assertThat(currentSource(registered.id()).repositoryId())
                .isEqualTo(originalSource.repositoryId());
        assertThat(jobs.claimNext(NOW.plusSeconds(1), NOW.minusSeconds(120))).isEmpty();

        catalog.update(
                registered.id(),
                new UpdateServiceCommand(
                        "Orders",
                        "GITLAB",
                        "https://gitlab.example.com/team/orders.git",
                        101L,
                        "main",
                        null,
                        false));
        assertThat(jdbc.sql("""
                                SELECT head_commit_sha
                                FROM repository_branch branch
                                JOIN source_repository repository ON repository.id = branch.repository_id
                                WHERE repository.service_id = :serviceId AND branch.name = 'main'
                                """)
                        .param("serviceId", registered.id())
                        .query(String.class)
                        .optional())
                .isEmpty();
    }

    @Test
    void rejectsSourceChangesWhileIndexingWorkIsActive() {
        ServiceCatalogView registered = catalog.register(command("Orders", 101, "main"));
        accept(registered.id(), FIRST_SHA, NOW);
        jobs.claimNext(NOW.plusSeconds(1), NOW.minusSeconds(120)).orElseThrow();
        catalog.changeActivation(registered.id(), false);

        assertThatThrownBy(() -> catalog.update(
                        registered.id(),
                        new UpdateServiceCommand(
                                "Orders",
                                "GITLAB",
                                "https://gitlab.example.com/team/orders.git",
                                101L,
                                "release",
                                null,
                                false)))
                .isInstanceOf(CatalogConflictException.class)
                .extracting("code")
                .isEqualTo("INDEXING_IN_PROGRESS");
    }

    @Test
    void listsServicesWithTheirGroupAndRewritesPathsWhenASubtreeMoves() {
        ServiceGroupView platform = serviceGroups.create(new SaveGroupCommand("Platform", null));
        ServiceGroupView billing =
                serviceGroups.create(new SaveGroupCommand("Billing", platform.id()));
        ServiceGroupView invoices =
                serviceGroups.create(new SaveGroupCommand("Invoices", billing.id()));
        ServiceGroupView payments = serviceGroups.create(new SaveGroupCommand("Payments", null));
        ServiceCatalogView orders = catalog.register(command("Orders", 101, "main", billing.id()));

        assertThat(orders.groupId()).isEqualTo(billing.id());
        assertThat(orders.groupPath()).isEqualTo("platform/billing");
        assertThat(catalog.list()).extracting(ServiceCatalogView::groupPath)
                .containsExactly("platform/billing");
        assertThat(serviceGroups.list())
                .filteredOn(group -> group.id().equals(billing.id()))
                .extracting(ServiceGroupView::serviceCount)
                .containsExactly(1);

        serviceGroups.update(billing.id(), new SaveGroupCommand("Billing", payments.id()));

        assertThat(serviceGroups.list())
                .extracting(ServiceGroupView::path, ServiceGroupView::depth)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("payments", 0),
                        org.assertj.core.groups.Tuple.tuple("payments/billing", 1),
                        org.assertj.core.groups.Tuple.tuple("payments/billing/invoices", 2),
                        org.assertj.core.groups.Tuple.tuple("platform", 0));
        assertThat(catalog.get(orders.id()).groupPath()).isEqualTo("payments/billing");
        assertThat(serviceGroups.list())
                .filteredOn(group -> group.id().equals(invoices.id()))
                .extracting(ServiceGroupView::parentGroupId)
                .containsExactly(billing.id());
    }

    @Test
    void keepsAGroupThatStillHoldsServicesAndAcceptsOnlyKnownGroups() {
        ServiceGroupView platform = serviceGroups.create(new SaveGroupCommand("Platform", null));
        ServiceCatalogView orders = catalog.register(command("Orders", 101, "main", platform.id()));

        assertThatThrownBy(() -> serviceGroups.delete(platform.id()))
                .isInstanceOf(CatalogConflictException.class)
                .extracting("code")
                .isEqualTo("GROUP_NOT_EMPTY");
        assertThatThrownBy(() -> catalog.register(command("Source", 102, "main", UUID.randomUUID())))
                .isInstanceOf(CatalogGroupNotFoundException.class);

        catalog.update(
                orders.id(),
                new UpdateServiceCommand(
                        "Orders",
                        "GITLAB",
                        "https://gitlab.example.com/team/orders.git",
                        101L,
                        "main",
                        null,
                        true));

        assertThat(catalog.get(orders.id()).groupId()).isNull();
        serviceGroups.delete(platform.id());
        assertThat(serviceGroups.list()).isEmpty();
    }

    private static RegisterServiceCommand command(String name, long projectId, String branch) {
        return command(name, projectId, branch, null);
    }

    private static RegisterServiceCommand command(
            String name, long projectId, String branch, UUID groupId) {
        String repositoryName = name.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9._-]+", "-");
        return new RegisterServiceCommand(
                name,
                "GITLAB",
                "https://gitlab.example.com/team/" + repositoryName + ".git",
                projectId,
                branch,
                groupId,
                true);
    }

    private UUID insertHistoricalCitation(UUID serviceId, UUID evidenceId) {
        UUID sessionId = UUID.randomUUID();
        UUID messageId = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO chat_session (id, service_id, title)
                        VALUES (:id, :serviceId, 'Historical source audit')
                        """)
                .param("id", sessionId)
                .param("serviceId", serviceId)
                .update();
        jdbc.sql("""
                        INSERT INTO chat_message (
                            id, session_id, sequence_no, role, content,
                            response_mode, delivery_status
                        ) VALUES (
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
                        ) VALUES (:messageId, :evidenceId, 1)
                        """)
                .param("messageId", messageId)
                .param("evidenceId", evidenceId)
                .update();
        return messageId;
    }

    private CatalogSource currentSource(UUID serviceId) {
        return jdbc.sql("""
                        SELECT repository_id, indexed_branch_id
                        FROM service_catalog_entry
                        WHERE service_id = :serviceId
                        """)
                .param("serviceId", serviceId)
                .query((resultSet, rowNumber) -> new CatalogSource(
                        resultSet.getObject("repository_id", UUID.class),
                        resultSet.getObject("indexed_branch_id", UUID.class)))
                .single();
    }

    private IndexedSource insertIndexedFile(UUID serviceId, CatalogSource source) {
        UUID commitId = UUID.randomUUID();
        UUID indexedCommitId = UUID.randomUUID();
        UUID fileId = UUID.randomUUID();
        String path = "src/main/java/com/acme/orders/OldController.java";
        jdbc.sql("""
                        INSERT INTO repository_commit (
                            id, repository_id, commit_sha, committed_at
                        ) VALUES (:id, :repositoryId, :commitSha, :committedAt)
                        """)
                .param("id", commitId)
                .param("repositoryId", source.repositoryId())
                .param("commitSha", FIRST_SHA)
                .param("committedAt", NOW.atOffset(ZoneOffset.UTC))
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
                .param("repositoryId", source.repositoryId())
                .param("branchId", source.branchId())
                .param("commitId", commitId)
                .param("commitSha", FIRST_SHA)
                .param("completedAt", NOW.atOffset(ZoneOffset.UTC))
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
                .param("repositoryId", source.repositoryId())
                .param("commitSha", FIRST_SHA)
                .param("path", path)
                .param("contentHash", "f".repeat(64))
                .param("indexedAt", NOW.atOffset(ZoneOffset.UTC))
                .update();
        return new IndexedSource(fileId, path);
    }

    private static float[] unitVector() {
        float[] vector = new float[EmbeddingProperties.APPROVED_DIMENSIONS];
        vector[0] = 1;
        return vector;
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Timed out while holding the catalog row lock");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(
                    "Interrupted while holding the catalog row lock", exception);
        }
    }

    private IndexingJob accept(UUID serviceId, String commitSha, Instant acceptedAt) {
        return jobs.accept(new IndexingJobRequest(
                        serviceId,
                        SourceProvider.GITLAB,
                        101,
                        "main",
                        null,
                        commitSha,
                        IndexingJobType.FULL,
                        IndexingTrigger.WEBHOOK,
                        null,
                        null),
                acceptedAt).job();
    }

    private static IndexingStatusUpdate update(IndexingJob job, IndexingStatus status) {
        return new IndexingStatusUpdate(
                job.id(), job.serviceId(), job.branchId(), status, job.targetCommitSha());
    }

    private void installFailureTrigger(
            String functionName, String tableName, String operation, String message) {
        jdbc.sql("""
                        CREATE FUNCTION %s()
                        RETURNS trigger
                        LANGUAGE plpgsql
                        AS $function$
                        BEGIN
                            RAISE EXCEPTION '%s';
                        END;
                        $function$
                        """
                        .formatted(functionName, message))
                .update();
        jdbc.sql("""
                        CREATE TRIGGER %s
                        BEFORE %s ON %s
                        FOR EACH ROW
                        EXECUTE FUNCTION %s()
                        """
                        .formatted(functionName, operation, tableName, functionName))
                .update();
    }

    private void dropFailureTrigger(String functionName, String tableName) {
        jdbc.sql("DROP TRIGGER IF EXISTS %s ON %s".formatted(functionName, tableName))
                .update();
        jdbc.sql("DROP FUNCTION IF EXISTS %s()".formatted(functionName)).update();
    }

    private record CatalogSource(UUID repositoryId, UUID branchId) {}

    private record IndexedSource(UUID fileId, String path) {}

    @TestConfiguration(proxyBeanMethods = false)
    static class SourceValidationStub {

        @Bean
        @Primary
        SourceRepositoryValidationPort sourceRepositoryValidationStub() {
            return new AcceptingSourceValidation();
        }
    }
}
