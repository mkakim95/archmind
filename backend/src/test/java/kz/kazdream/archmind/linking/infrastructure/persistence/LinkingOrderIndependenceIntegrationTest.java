package kz.kazdream.archmind.linking.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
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
import kz.kazdream.archmind.linking.application.SingleArchitectureReconciliationWorker;
import kz.kazdream.archmind.linking.application.port.in.ArchitectureReconciliationRequestPort;
import kz.kazdream.archmind.linking.application.port.out.ArchitectureLinkingFactQueryPort;
import kz.kazdream.archmind.linking.application.port.out.ArchitectureReconciliationJobStore;
import kz.kazdream.archmind.linking.application.port.out.LinkingFactAccess;
import kz.kazdream.archmind.linking.application.port.out.ProjectionReadinessQueryPort;
import kz.kazdream.archmind.linking.domain.DeterministicUuid;
import kz.kazdream.archmind.linking.domain.LinkingContext;
import kz.kazdream.archmind.linking.domain.LinkingFactDetail;
import kz.kazdream.archmind.linking.domain.LinkingFactRequirement;
import kz.kazdream.archmind.linking.domain.LinkingFacts;
import kz.kazdream.archmind.linking.domain.LinkingNode;
import kz.kazdream.archmind.linking.domain.LinkingNodeIdentity;
import kz.kazdream.archmind.linking.domain.LinkingRelationIdentity;
import kz.kazdream.archmind.linking.domain.LinkingService;
import kz.kazdream.archmind.linking.domain.ProjectionAvailability;
import kz.kazdream.archmind.linking.domain.RequiredLinkingFacts;
import kz.kazdream.archmind.linking.domain.StableHash;
import kz.kazdream.archmind.retrieval.application.HybridRetrievalService;
import kz.kazdream.archmind.retrieval.domain.RetrievalRequest;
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
            "archmind.indexing.poll-interval=1h",
            "archmind.ai.embedding.poll-interval=1h",
            "archmind.linking.poll-interval=1h",
            "archmind.linking.startup-scan-delay=1h"
        })
@Testcontainers(disabledWithoutDocker = true)
class LinkingOrderIndependenceIntegrationTest {

    private static final Instant NOW = Instant.parse("2026-08-05T10:00:00Z");
    private static final OffsetDateTime DB_NOW = NOW.atOffset(ZoneOffset.UTC);
    private static final UUID TEST_NAMESPACE =
            UUID.fromString("6ca63c4d-e6de-581b-b171-d95318b3ebd2");
    private static final UUID CALLER_ID = id("origin-component");
    private static final UUID TARGET_ID = id("target-component");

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
    ArchitectureReconciliationRequestPort requests;

    @Autowired
    ArchitectureReconciliationJobStore jobs;

    @Autowired
    SingleArchitectureReconciliationWorker worker;

    @Autowired
    ProjectionReadinessQueryPort readiness;

    @Autowired
    ArchitectureLinkingFactQueryPort facts;

    @Autowired
    HybridRetrievalService retrieval;

    @Autowired
    ArchitectureProjectionStartup startup;

    /**
     * The scheduled startup scan is delayed out of the way so it cannot sweep
     * canonical resources while a test observes them; every test runs it here
     * instead, because publication needs the stored contract synchronized.
     */
    @BeforeEach
    void setUp() {
        clearServices();
        startup.run();
    }

    @Test
    void publishesTheSameVerifiedGraphAndOrderedPathInEitherIndexingOrder() {
        ProjectionResult callerFirst = project(true);

        clearServices();
        ProjectionResult targetFirst = project(false);

        assertThat(targetFirst.interactions()).containsExactlyElementsOf(callerFirst.interactions());
        assertThat(targetFirst.englishStepIds()).containsExactlyElementsOf(callerFirst.englishStepIds());
        assertThat(targetFirst.russianStepIds()).containsExactlyElementsOf(callerFirst.russianStepIds());
        assertThat(targetFirst.englishStepIds()).containsExactlyElementsOf(targetFirst.russianStepIds());
    }

    @Test
    void publishesAnAuthoritativeEmptyProjectionForARepositoryWithoutKnownFacts() {
        ServiceFixture service = createService(id("plain-component"), "plain-component", 9903);

        requests.request(service.id(), service.indexedCommitId(), "TEST_EMPTY_REPOSITORY");
        assertThat(worker.runOne()).isTrue();

        assertThat(readiness.aggregate(Set.of(service.id())))
                .isEqualTo(ProjectionAvailability.READY);
        assertThat(jdbc.sql("""
                                SELECT COUNT(*)
                                FROM active_service_resource_interaction
                                WHERE service_id = :serviceId
                                """)
                        .param("serviceId", service.id())
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    void identicalReconciliationAdvancesOnlyTheProjectionFrontier() {
        ServiceFixture caller = createCaller();
        publishInitial(caller);
        ProjectionPublication first = projectionPublication(caller.id());

        requests.request(caller.id(), caller.indexedCommitId(), "TEST_IDENTICAL_RECONCILIATION");
        assertThat(worker.runOne()).isTrue();
        ProjectionPublication second = projectionPublication(caller.id());

        assertThat(first.contentHash()).isNotBlank();
        assertThat(first.materializedGeneration()).isEqualTo(first.completedGeneration());
        assertThat(second.contentHash()).isEqualTo(first.contentHash());
        assertThat(second.completedGeneration()).isGreaterThan(first.completedGeneration());
        assertThat(second.materializedGeneration()).isEqualTo(first.materializedGeneration());
        assertThat(second.activeInteractionCount()).isEqualTo(1);
        assertThat(readiness.aggregate(Set.of(caller.id())))
                .isEqualTo(ProjectionAvailability.READY);
    }

    @Test
    void reconciliationDeletesOnlyTheCanonicalResourcesItReleased() {
        ServiceFixture target = createTarget();
        publishInitial(target);
        UUID releasedResource = canonicalResourceIds().getFirst();
        UUID foreignOrphan = insertUnreferencedResource();

        retargetExposedEndpoint(target);
        requests.request(target.id(), target.indexedCommitId(), "TEST_RESOURCE_RELEASED");
        assertThat(worker.runOne()).isTrue();

        assertThat(canonicalResourceIds())
                .as("a publication touches its own released resources only")
                .doesNotContain(releasedResource)
                .contains(foreignOrphan)
                .hasSize(2);
        assertThat(referencedCanonicalResourceCount()).isOne();
    }

    @Test
    void startupSweepsCanonicalResourcesLeftWithoutAnyInteraction() {
        ServiceFixture target = createTarget();
        publishInitial(target);
        UUID foreignOrphan = insertUnreferencedResource();

        startup.run();

        assertThat(canonicalResourceIds()).doesNotContain(foreignOrphan).hasSize(1);
        assertThat(referencedCanonicalResourceCount()).isOne();
    }

    @Test
    void staleAttemptCannotHeartbeatOrCompleteAReclaimedJob() {
        ServiceFixture service = createService(id("lease-component"), "lease-component", 9905);
        requests.request(service.id(), service.indexedCommitId(), "TEST_LEASE_FENCING");
        Instant firstClaimAt = Instant.now().plusSeconds(1);
        var first = jobs.claimNext(firstClaimAt, firstClaimAt.minusSeconds(120)).orElseThrow();
        Instant secondClaimAt = firstClaimAt.plusSeconds(180);
        var second = jobs.claimNext(secondClaimAt, secondClaimAt.minusSeconds(120)).orElseThrow();

        assertThat(second.id()).isEqualTo(first.id());
        assertThat(second.attemptCount()).isEqualTo(first.attemptCount() + 1);
        assertThat(jobs.heartbeat(
                        first.id(), first.attemptCount(), secondClaimAt.plusSeconds(1)))
                .isFalse();
        assertThat(jobs.markRetryable(
                        first.id(),
                        first.attemptCount(),
                        "stale failure",
                        secondClaimAt.plusSeconds(30),
                        secondClaimAt.plusSeconds(1)))
                .isFalse();
        assertThat(jobs.markCompleted(
                        first.id(), first.attemptCount(), secondClaimAt.plusSeconds(1)))
                .isFalse();
        assertThat(jobs.heartbeat(
                        second.id(), second.attemptCount(), secondClaimAt.plusSeconds(1)))
                .isTrue();
        assertThat(jobs.markCompleted(
                        second.id(), second.attemptCount(), secondClaimAt.plusSeconds(2)))
                .isTrue();
    }

    @Test
    void recoveryRevivesAPendingFrontierWhoseJobKeptAnOutdatedCommit() {
        ServiceFixture service = createService(id("recovery-component"), "recovery-component", 9906);
        ServiceFixture other = createService(id("recovery-peer-component"), "recovery-peer", 9907);
        requests.request(service.id(), service.indexedCommitId(), "TEST_RECOVERY");
        assertThat(worker.runOne()).isTrue();
        // A frontier left PENDING while its only job for that generation finished against another
        // commit: neither predicate may skip it, or the projection would never be rebuilt.
        jdbc.sql("""
                        UPDATE architecture_projection_frontier
                        SET status = 'PENDING', indexed_commit_id = :commitId
                        WHERE service_id = :serviceId
                        """)
                .param("commitId", other.indexedCommitId())
                .param("serviceId", service.id())
                .update();

        assertThat(jobs.recoverLostRequests(NOW)).isEqualTo(1);

        assertThat(jdbc.sql("""
                                SELECT status || ' ' || (indexed_commit_id = :commitId)
                                FROM architecture_reconciliation_job
                                WHERE service_id = :serviceId
                                """)
                        .param("commitId", other.indexedCommitId())
                        .param("serviceId", service.id())
                        .query(String.class)
                        .single())
                .isEqualTo("RETRY true");
        assertThat(liveJobServiceIds()).containsExactly(service.id());
    }

    @Test
    void fansOutOnlyToUnresolvedOrConfirmedDependents() {
        ServiceFixture caller = createCaller();
        publishInitial(caller);
        ServiceFixture unrelated = createService(id("unrelated-component"), "unrelated-component", 9904);
        publishInitial(unrelated);
        ServiceFixture target = createTarget();

        requests.requestAffectedBy(target.id(), "TEST_TARGET_FACTS_ADDED");

        assertThat(liveJobServiceIds()).containsExactly(caller.id());
        assertThat(readiness.aggregate(Set.of(unrelated.id())))
                .isEqualTo(ProjectionAvailability.READY);
        assertThat(worker.runOne()).isTrue();
        assertThat(worker.runOne()).isFalse();
        assertThat(jdbc.sql("""
                                SELECT interaction.status
                                FROM service_resource_interaction interaction
                                JOIN canonical_architecture_resource resource
                                  ON resource.id = interaction.resource_id
                                WHERE interaction.service_id = :serviceId
                                  AND resource.namespace_key = :targetNamespace
                                """)
                        .param("serviceId", caller.id())
                        .param("targetNamespace", target.id().toString())
                        .query(String.class)
                        .single())
                .isEqualTo("CONFIRMED");

        requests.requestAffectedBy(target.id(), "TEST_TARGET_FACTS_CHANGED");

        assertThat(liveJobServiceIds()).containsExactly(caller.id());
        assertThat(readiness.aggregate(Set.of(unrelated.id())))
                .isEqualTo(ProjectionAvailability.READY);
    }

    @Test
    void readsOnlyTheDeclaredFactTypesAtTheDeclaredBandAndDetail() {
        ServiceFixture caller = createCaller();
        createTarget();

        LinkingContext nothingDeclared = facts.open(
                        caller.id(), caller.indexedCommitId(), RequiredLinkingFacts.none())
                .context();
        LinkingContext ownCallSites = facts.open(
                        caller.id(),
                        caller.indexedCommitId(),
                        RequiredLinkingFacts.builder()
                                .nodes(
                                        LinkingFactRequirement.ownOnly(LinkingFactDetail.FULL),
                                        "CODE_SYMBOL")
                                .build())
                .context();

        assertThat(nothingDeclared.nodes()).isEmpty();
        assertThat(nothingDeclared.relations()).isEmpty();
        assertThat(nothingDeclared.services())
                .as("an own-service declaration must not read the installation catalog")
                .extracting(LinkingService::id)
                .containsExactly(CALLER_ID);

        assertThat(ownCallSites.nodes())
                .extracting(LinkingNode::serviceId, LinkingNode::type)
                .containsExactly(tuple(CALLER_ID, "CODE_SYMBOL"));
        assertThat(ownCallSites.relations()).isEmpty();
        assertThat(ownCallSites.services())
                .extracting(LinkingService::id)
                .containsExactly(CALLER_ID);
    }

    @Test
    void indexesPeerFactsWithoutEvidenceAndOnlyForTheServicesAsked() {
        ServiceFixture caller = createCaller();
        createTarget();

        LinkingFactAccess access = facts.open(
                caller.id(), caller.indexedCommitId(), crossServiceEndpoints());
        LinkingFacts requestedPeer = access.hydrator().peers(Set.of(TARGET_ID));
        LinkingFacts unaskedPeer = access.hydrator().peers(Set.of(CALLER_ID));

        assertThat(access.context().nodes())
                .as("the caller exposes nothing, so its own slice stays empty")
                .isEmpty();
        assertThat(access.context().services())
                .as("a cross-service declaration needs the catalog to recognize peers")
                .extracting(LinkingService::id)
                .contains(CALLER_ID, TARGET_ID);

        assertThat(requestedPeer.nodes())
                .as("a peer index must carry no evidence")
                .isEmpty();
        assertThat(requestedPeer.relations()).isEmpty();
        assertThat(requestedPeer.nodeIndex())
                .extracting(LinkingNodeIdentity::serviceId, LinkingNodeIdentity::type)
                .containsExactly(tuple(TARGET_ID, "API_ENDPOINT"));
        assertThat(requestedPeer.relationIndex())
                .extracting(LinkingRelationIdentity::serviceId, LinkingRelationIdentity::type)
                .containsExactly(tuple(TARGET_ID, "EXPOSES_API"));

        assertThat(unaskedPeer.isEmpty())
                .as("the service being reconciled is never its own peer")
                .isTrue();
    }

    @Test
    void hydratesTheEvidenceOfAnIdentifiedPeerFactAndNothingElse() {
        ServiceFixture caller = createCaller();
        ServiceFixture target = createTarget();

        LinkingFactAccess access = facts.open(
                caller.id(), caller.indexedCommitId(), crossServiceEndpoints());
        LinkingFacts peer = access.hydrator().peers(Set.of(TARGET_ID));
        UUID endpointId = peer.nodeIndex().getFirst().id();
        UUID exposureId = peer.relationIndex().getFirst().id();
        LinkingFacts hydrated = access.hydrator().hydrate(Set.of(endpointId), Set.of(exposureId));

        assertThat(hydrated.nodes())
                .singleElement()
                .satisfies(node -> {
                    assertThat(node.id()).isEqualTo(endpointId);
                    assertThat(node.evidence()).isNotEmpty().allSatisfy(evidence -> {
                        assertThat(evidence.serviceId()).isEqualTo(TARGET_ID);
                        assertThat(evidence.commitSha()).isEqualTo(target.commitSha());
                    });
                });
        assertThat(hydrated.relations())
                .singleElement()
                .satisfies(relation -> {
                    assertThat(relation.id()).isEqualTo(exposureId);
                    assertThat(relation.evidence()).isNotEmpty();
                });
        assertThat(hydrated.nodeIndex()).isEmpty();
        assertThat(hydrated.relationIndex()).isEmpty();
        assertThat(access.hydrator().hydrate(Set.of(), Set.of()).isEmpty()).isTrue();
    }

    @Test
    void refusesToHydrateAFactTypeThatWasNeverDeclared() {
        ServiceFixture caller = createCaller();
        createTarget();

        LinkingFactAccess declaredEndpoints = facts.open(
                caller.id(), caller.indexedCommitId(), crossServiceEndpoints());
        UUID endpointId = declaredEndpoints.hydrator()
                .peers(Set.of(TARGET_ID))
                .nodeIndex()
                .getFirst()
                .id();
        LinkingFactAccess declaredCallSites = facts.open(
                caller.id(),
                caller.indexedCommitId(),
                RequiredLinkingFacts.builder()
                        .nodes(LinkingFactRequirement.ownOnly(LinkingFactDetail.FULL), "CODE_SYMBOL")
                        .build());

        assertThat(declaredCallSites.hydrator().hydrate(Set.of(endpointId), Set.of()).isEmpty())
                .isTrue();
    }

    @Test
    void attachesEveryActiveEvidenceSourceToTheFactItSupports() {
        ServiceFixture target = createTarget();

        LinkingContext loaded = facts.open(
                        target.id(),
                        target.indexedCommitId(),
                        RequiredLinkingFacts.builder()
                                .nodes(
                                        LinkingFactRequirement.ownOnly(LinkingFactDetail.FULL),
                                        "API_ENDPOINT")
                                .relations(
                                        LinkingFactRequirement.ownOnly(LinkingFactDetail.FULL),
                                        "EXPOSES_API")
                                .build())
                .context();

        assertThat(loaded.nodes()).isNotEmpty().allSatisfy(node -> assertThat(node.evidence())
                .isNotEmpty()
                .allSatisfy(evidence -> {
                    assertThat(evidence.serviceId()).isEqualTo(node.serviceId());
                    assertThat(evidence.filePath()).isEqualTo(target.path());
                    assertThat(evidence.commitSha()).isEqualTo(target.commitSha());
                }));
        assertThat(loaded.relations()).isNotEmpty().allSatisfy(relation ->
                assertThat(relation.evidence()).isNotEmpty());
    }

    @Test
    void retiringRequiredCallSiteEvidenceHidesOnlyTheUnsupportedInteraction() {
        project(true);
        UUID callSiteEvidence = jdbc.sql("""
                        SELECT support.evidence_id
                        FROM service_resource_interaction interaction
                        JOIN service_resource_interaction_evidence support
                          ON support.interaction_id = interaction.id
                         AND support.support_role = 'CALL_SITE'
                        WHERE interaction.service_id = :serviceId
                          AND interaction.interaction_type = 'CALLS_HTTP'
                        """)
                .param("serviceId", CALLER_ID)
                .query(UUID.class)
                .single();

        jdbc.sql("UPDATE evidence SET retired_at = CURRENT_TIMESTAMP WHERE id = :id")
                .param("id", callSiteEvidence)
                .update();

        assertThat(activeInteractionTypes())
                .containsExactly("EXPOSES_API")
                .doesNotContain("CALLS_HTTP");
    }

    /** Endpoints in full for the reconciled service, as an index for its peers. */
    private static RequiredLinkingFacts crossServiceEndpoints() {
        return RequiredLinkingFacts.builder()
                .nodes(
                        LinkingFactRequirement.of(
                                LinkingFactDetail.FULL, LinkingFactDetail.IDENTITY),
                        "API_ENDPOINT")
                .relations(
                        LinkingFactRequirement.of(
                                LinkingFactDetail.FULL, LinkingFactDetail.IDENTITY),
                        "EXPOSES_API")
                .build();
    }

    private ProjectionResult project(boolean callerFirst) {
        if (callerFirst) {
            ServiceFixture caller = createCaller();
            publishInitial(caller);
            ServiceFixture target = createTarget();
            publishAndFanOut(target, 2);
        } else {
            ServiceFixture target = createTarget();
            publishInitial(target);
            ServiceFixture caller = createCaller();
            publishAndFanOut(caller, 1);
        }
        assertThat(readiness.aggregate(Set.of(CALLER_ID, TARGET_ID)))
                .isEqualTo(ProjectionAvailability.READY);
        List<InteractionRow> interactions = interactionRows();
        assertThat(interactions)
                .extracting(InteractionRow::interactionType)
                .containsExactlyInAnyOrder("CALLS_HTTP", "EXPOSES_API");

        var english = retrieval.retrieve(RetrievalRequest.defaults(
                "What happens to origin-component through `/v1/assets/{assetId}`?",
                Set.of(CALLER_ID, TARGET_ID)));
        var russian = retrieval.retrieve(RetrievalRequest.defaults(
                "Что происходит с origin-component через `/v1/assets/{assetId}`?",
                Set.of(CALLER_ID, TARGET_ID)));
        assertThat(english.paths())
                .as("English path availability=%s, projection=%s, state=%s",
                        english.pathAvailability(), english.projectionAvailability(), pathState())
                .isNotEmpty();
        assertThat(russian.paths())
                .as("Russian path availability=%s, projection=%s, state=%s",
                        russian.pathAvailability(), russian.projectionAvailability(), pathState())
                .isNotEmpty();
        return new ProjectionResult(
                interactions,
                english.paths().getFirst().steps().stream().map(step -> step.id()).toList(),
                russian.paths().getFirst().steps().stream().map(step -> step.id()).toList());
    }

    private void publishInitial(ServiceFixture service) {
        requests.request(service.id(), service.indexedCommitId(), "TEST_INITIAL_INDEX");
        assertThat(worker.runOne()).isTrue();
    }

    private void publishAndFanOut(ServiceFixture changed, int expectedJobs) {
        requests.request(changed.id(), changed.indexedCommitId(), "TEST_INDEX_COMPLETED");
        requests.requestAffectedBy(changed.id(), "TEST_RELATED_FACTS_CHANGED");
        int processed = 0;
        while (worker.runOne()) {
            processed++;
            if (processed > 10) {
                throw new IllegalStateException("reconciliation queue did not drain");
            }
        }
        assertThat(processed).isEqualTo(expectedJobs);
    }

    private ServiceFixture createCaller() {
        ServiceFixture fixture = createService(CALLER_ID, "origin-component", 9901);
        Evidence callEvidence = evidence(fixture, "call-site", 11, 15);
        supportedNode(
                fixture,
                NodeType.CODE_SYMBOL,
                "http-client-call",
                "arbitrary client call",
                """
                        {
                          "kind":"HTTP_CLIENT_CALL",
                          "targetIdentity":"target-component.internal:8080",
                          "httpMethod":"GET",
                          "path":"/v1/assets/42"
                        }
                        """,
                callEvidence);
        return fixture;
    }

    private ServiceFixture createTarget() {
        ServiceFixture fixture = createService(TARGET_ID, "target-component", 9902);
        Evidence endpointEvidence = evidence(fixture, "target-endpoint", 20, 25);
        ArchitectureNode handler = supportedNode(
                fixture,
                NodeType.CODE_SYMBOL,
                "endpoint-handler",
                "arbitrary endpoint handler",
                "{}",
                endpointEvidence);
        ArchitectureNode endpoint = supportedNode(
                fixture,
                NodeType.API_ENDPOINT,
                "GET /v1/assets/{assetId}",
                "GET /v1/assets/{assetId}",
                """
                        {
                          "httpMethod":"GET",
                          "path":"/v1/assets/{assetId}",
                          "pathResolved":true
                        }
                        """,
                endpointEvidence);
        ArchitectureRelation exposure = knowledge.upsertRelation(new ArchitectureRelation(
                id("target-exposure"),
                fixture.id(),
                handler.id(),
                endpoint.id(),
                RelationType.EXPOSES_API,
                "exposes-target-endpoint",
                "{}",
                NOW,
                NOW));
        knowledge.attachRelationEvidence(exposure.id(), endpointEvidence);
        return fixture;
    }

    /** Moves the exposed endpoint to another path, so its canonical resource identity changes. */
    private void retargetExposedEndpoint(ServiceFixture fixture) {
        supportedNode(
                fixture,
                NodeType.API_ENDPOINT,
                "GET /v1/assets/{assetId}",
                "GET /v2/assets/{assetId}",
                """
                        {
                          "httpMethod":"GET",
                          "path":"/v2/assets/{assetId}",
                          "pathResolved":true
                        }
                        """,
                evidence(fixture, "target-endpoint", 20, 25));
    }

    private UUID insertUnreferencedResource() {
        UUID orphanId = id("orphan-canonical-resource");
        jdbc.sql("""
                        INSERT INTO canonical_architecture_resource (
                            id, resource_kind, namespace_key, canonical_key,
                            display_name, attributes
                        ) VALUES (
                            :id, 'API_ENDPOINT', 'unresolved:test',
                            'GET /obsolete', 'GET /obsolete', '{}'::jsonb
                        )
                        """)
                .param("id", orphanId)
                .update();
        return orphanId;
    }

    private List<UUID> canonicalResourceIds() {
        return jdbc.sql("""
                        SELECT resource.id
                        FROM canonical_architecture_resource resource
                        ORDER BY resource.id
                        """)
                .query(UUID.class)
                .list();
    }

    private int referencedCanonicalResourceCount() {
        return jdbc.sql("""
                        SELECT COUNT(*)
                        FROM canonical_architecture_resource resource
                        JOIN service_resource_interaction interaction
                          ON interaction.resource_id = resource.id
                        """)
                .query(Integer.class)
                .single();
    }

    private ArchitectureNode supportedNode(
            ServiceFixture fixture,
            NodeType type,
            String key,
            String label,
            String attributes,
            Evidence evidence) {
        ArchitectureNode node = knowledge.upsertNode(new ArchitectureNode(
                id(fixture.key() + ":" + key),
                fixture.id(),
                type,
                key,
                label,
                attributes,
                NOW,
                NOW));
        return knowledge.upsertNodeWithEvidence(node, evidence).node();
    }

    private Evidence evidence(
            ServiceFixture fixture, String name, int startLine, int endLine) {
        return new Evidence(
                id(fixture.key() + ":evidence:" + name),
                fixture.id(),
                fixture.fileId(),
                fixture.repositoryId(),
                fixture.path(),
                startLine,
                endLine,
                fixture.commitSha(),
                "synthetic-http-capability",
                "1.0.0",
                new BigDecimal("1.0000"),
                StableHash.sha256(fixture.key() + ":" + name),
                null,
                NOW);
    }

    private ServiceFixture createService(UUID serviceId, String key, long projectId) {
        UUID repositoryId = id(key + ":repository");
        UUID branchId = id(key + ":branch");
        UUID commitId = id(key + ":source-commit");
        UUID indexedCommitId = id(key + ":indexed-commit");
        UUID fileId = id(key + ":file");
        String commitSha = StableHash.sha256(key).substring(0, 40);
        String path = "src/arbitrary/ArchitectureFacts.txt";
        jdbc.sql("""
                        INSERT INTO registered_service (id, stable_key, display_name)
                        VALUES (:id, :key, :name)
                        """)
                .param("id", serviceId)
                .param("key", key)
                .param("name", "Arbitrary " + key)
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
                .param("key", key + "-repository")
                .param("name", "Arbitrary " + key + " repository")
                .param("uri", "https://git.example.test/arbitrary/" + key + ".git")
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
        return new ServiceFixture(
                serviceId, key, repositoryId, indexedCommitId, fileId, commitSha, path);
    }

    private List<InteractionRow> interactionRows() {
        return jdbc.sql("""
                        SELECT interaction.service_id,
                               interaction.interaction_type,
                               interaction.stable_key,
                               interaction.resource_id,
                               interaction.status
                        FROM active_service_resource_interaction interaction
                        WHERE interaction.service_id IN (:serviceIds)
                        ORDER BY interaction.service_id, interaction.interaction_type
                        """)
                .param("serviceIds", Set.of(CALLER_ID, TARGET_ID))
                .query((rs, rowNumber) -> new InteractionRow(
                        rs.getObject("service_id", UUID.class),
                        rs.getString("interaction_type"),
                        rs.getString("stable_key"),
                        rs.getObject("resource_id", UUID.class),
                        rs.getString("status")))
                .list();
    }

    private List<String> activeInteractionTypes() {
        return jdbc.sql("""
                        SELECT interaction_type
                        FROM active_service_resource_interaction
                        WHERE service_id IN (:serviceIds)
                        ORDER BY interaction_type
                        """)
                .param("serviceIds", Set.of(CALLER_ID, TARGET_ID))
                .query(String.class)
                .list();
    }

    private List<UUID> liveJobServiceIds() {
        return jdbc.sql("""
                        SELECT service_id
                        FROM architecture_reconciliation_job
                        WHERE status IN ('PENDING', 'RUNNING', 'RETRY')
                        ORDER BY service_id
                        """)
                .query(UUID.class)
                .list();
    }

    private ProjectionPublication projectionPublication(UUID serviceId) {
        return jdbc.sql("""
                        SELECT frontier.completed_generation,
                               interaction.generation AS materialized_generation,
                               frontier.projection_content_hash,
                               (
                                   SELECT COUNT(*)
                                   FROM active_service_resource_interaction active
                                   WHERE active.service_id = frontier.service_id
                               ) AS active_interaction_count
                        FROM architecture_projection_frontier frontier
                        JOIN service_resource_interaction interaction
                          ON interaction.service_id = frontier.service_id
                        WHERE frontier.service_id = :serviceId
                        """)
                .param("serviceId", serviceId)
                .query((rs, rowNumber) -> new ProjectionPublication(
                        rs.getLong("completed_generation"),
                        rs.getLong("materialized_generation"),
                        rs.getString("projection_content_hash"),
                        rs.getInt("active_interaction_count")))
                .single();
    }

    private String pathState() {
        return jdbc.sql("""
                        SELECT jsonb_build_object(
                            'serviceSeedCount', (
                                SELECT COUNT(*)
                                FROM registered_service service
                                WHERE service.id IN (:serviceIds)
                                  AND position(lower(service.stable_key)
                                      IN lower(:query)) > 0
                            ),
                            'interactions', COALESCE((
                                SELECT jsonb_agg(jsonb_build_object(
                                    'type', interaction.interaction_type,
                                    'service', interaction.service_id,
                                    'resource', interaction.resource_id,
                                    'direction', interaction.attributes ->> 'direction',
                                    'confidence', interaction.confidence
                                ) ORDER BY interaction.interaction_type)
                                FROM active_service_resource_interaction interaction
                                WHERE interaction.service_id IN (:serviceIds)
                            ), '[]'::jsonb)
                        )::text
                        """)
                .param("serviceIds", Set.of(CALLER_ID, TARGET_ID))
                .param("query", "What happens to origin-component through `/v1/assets/{assetId}`?")
                .query(String.class)
                .single();
    }

    /**
     * Canonical resources are shared by every service, so truncating services
     * alone would leave them behind for the next test now that publication only
     * sweeps the resources it released itself.
     */
    private void clearServices() {
        jdbc.sql("TRUNCATE TABLE registered_service, canonical_architecture_resource CASCADE")
                .update();
    }

    private static UUID id(String name) {
        return DeterministicUuid.v5(TEST_NAMESPACE, name);
    }

    private record ServiceFixture(
            UUID id,
            String key,
            UUID repositoryId,
            UUID indexedCommitId,
            UUID fileId,
            String commitSha,
            String path) {}

    private record InteractionRow(
            UUID serviceId,
            String interactionType,
            String stableKey,
            UUID resourceId,
            String status) {}

    private record ProjectionResult(
            List<InteractionRow> interactions,
            List<String> englishStepIds,
            List<String> russianStepIds) {}

    private record ProjectionPublication(
            long completedGeneration,
            long materializedGeneration,
            String contentHash,
            int activeInteractionCount) {}
}
