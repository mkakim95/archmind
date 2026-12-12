package kz.kazdream.archmind.linking.infrastructure.persistence;

import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import kz.kazdream.archmind.linking.application.port.out.ArchitectureProjectionStore;
import kz.kazdream.archmind.linking.domain.CanonicalResource;
import kz.kazdream.archmind.linking.domain.InteractionSupport;
import kz.kazdream.archmind.linking.domain.ResolvedInteraction;
import kz.kazdream.archmind.operations.infrastructure.OperationsMetrics;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Repository
public class JdbcArchitectureProjectionStore implements ArchitectureProjectionStore {

    private static final int BATCH_SIZE = 1_000;

    private static final String UPSERT_RESOURCE_SQL = """
            INSERT INTO canonical_architecture_resource (
                id, resource_kind, namespace_key, canonical_key,
                display_name, attributes, created_at, updated_at
            ) VALUES (?, ?, ?, ?, ?, CAST(? AS jsonb), CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
            ON CONFLICT (id) DO UPDATE
            SET display_name = EXCLUDED.display_name,
                attributes = EXCLUDED.attributes,
                updated_at = CURRENT_TIMESTAMP
            WHERE canonical_architecture_resource.resource_kind = EXCLUDED.resource_kind
              AND canonical_architecture_resource.namespace_key = EXCLUDED.namespace_key
              AND canonical_architecture_resource.canonical_key = EXCLUDED.canonical_key
            """;

    private static final String INSERT_INTERACTION_SQL = """
            INSERT INTO service_resource_interaction (
                id, service_id, indexed_commit_id, resource_id,
                interaction_type, status, confidence, stable_key,
                generation, resolver_name, resolver_version,
                required_evidence_roles, attributes, created_at, updated_at
            ) VALUES (
                ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?,
                ?, CAST(? AS jsonb), CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
            )
            """;

    private static final String INSERT_EVIDENCE_SUPPORT_SQL = """
            INSERT INTO service_resource_interaction_evidence (
                interaction_id, evidence_id, support_role
            ) VALUES (?, ?, ?)
            ON CONFLICT DO NOTHING
            """;

    private final JdbcClient jdbc;
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final CanonicalResourceOrphanCleaner orphanCleaner;
    private final ArchitectureProjectionContentHasher contentHasher;

    public JdbcArchitectureProjectionStore(
            JdbcClient jdbc,
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            CanonicalResourceOrphanCleaner orphanCleaner) {
        this.jdbc = jdbc;
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.orphanCleaner = orphanCleaner;
        this.contentHasher = new ArchitectureProjectionContentHasher(objectMapper);
    }

    @Override
    @Transactional
    public boolean replace(
            UUID serviceId,
            UUID indexedCommitId,
            long generation,
            int analysisContractVersion,
            String resolverSetVersion,
            List<ResolvedInteraction> interactions) {
        validate(serviceId, generation, interactions);
        String contentHash = contentHasher.hash(interactions);
        PublishableFrontier frontier = lockPublishableFrontier(
                serviceId, indexedCommitId, generation, analysisContractVersion, resolverSetVersion);
        if (frontier == null) {
            return false;
        }

        if (!Objects.equals(frontier.contentHash(), contentHash)
                || !frontier.reusableForCommit()) {
            replaceRows(serviceId, indexedCommitId, generation, interactions);
        }
        publishFrontier(
                serviceId,
                indexedCommitId,
                generation,
                analysisContractVersion,
                resolverSetVersion,
                contentHash);
        // A peer change can enqueue another generation for a publication that was already ready.
        if (frontier.awaitingSince() != null) {
            OperationsMetrics.GLOBAL.projectionReady(Duration.between(frontier.awaitingSince().toInstant(), Instant.now()));
        }
        return true;
    }

    private PublishableFrontier lockPublishableFrontier(
            UUID serviceId,
            UUID indexedCommitId,
            long generation,
            int analysisContractVersion,
            String resolverSetVersion) {
        return jdbc.sql("""
                        SELECT frontier.projection_content_hash,
                               CASE WHEN frontier.completed_at IS NULL OR frontier.completed_at < revision.completed_at
                                    THEN revision.completed_at END AS awaiting_since,
                               frontier.resolver_set_version IS NOT DISTINCT FROM :resolverVersion AND NOT EXISTS (
                                   SELECT 1
                                   FROM service_resource_interaction interaction
                                   WHERE interaction.service_id = frontier.service_id
                                     AND interaction.indexed_commit_id <> :commitId
                               ) AS reusable_for_commit
                        FROM architecture_projection_frontier frontier
                        JOIN published_application_revision published
                          ON published.service_id = frontier.service_id
                         AND published.indexed_commit_id = frontier.indexed_commit_id
                         AND published.publication_generation = frontier.publication_generation
                        JOIN indexed_commit revision ON revision.id = published.indexed_commit_id
                        JOIN architecture_projection_contract contract ON contract.id = 1
                        WHERE frontier.service_id = :serviceId
                          AND frontier.indexed_commit_id = :commitId
                          AND frontier.requested_generation = :generation
                          AND frontier.status = 'PENDING'
                          AND contract.analysis_contract_version = :analysisVersion
                          AND contract.resolver_set_version = :resolverVersion
                        FOR UPDATE OF frontier
                        """)
                .param("serviceId", serviceId)
                .param("commitId", indexedCommitId)
                .param("generation", generation)
                .param("analysisVersion", analysisContractVersion)
                .param("resolverVersion", resolverSetVersion)
                .query((rs, rowNumber) -> new PublishableFrontier(
                        rs.getString("projection_content_hash"),
                        rs.getBoolean("reusable_for_commit"),
                        rs.getObject("awaiting_since", OffsetDateTime.class)))
                .optional()
                .orElse(null);
    }

    /**
     * Only the resources this service stopped referencing become orphan
     * candidates. A full table sweep would scan and lock rows owned by every
     * other service on every publication, see {@code CanonicalResourceOrphanCleaner}.
     */
    private void replaceRows(
            UUID serviceId,
            UUID indexedCommitId,
            long generation,
            List<ResolvedInteraction> interactions) {
        Set<UUID> released = deleteInteractions(serviceId);
        upsertResources(interactions);
        insertInteractions(indexedCommitId, generation, interactions);
        insertSupport(interactions);
        interactions.forEach(interaction -> released.remove(interaction.resource().id()));
        orphanCleaner.deleteReleased(released);
    }

    private Set<UUID> deleteInteractions(UUID serviceId) {
        return new LinkedHashSet<>(jdbc.sql("""
                        DELETE FROM service_resource_interaction
                        WHERE service_id = :serviceId
                        RETURNING resource_id
                        """)
                .param("serviceId", serviceId)
                .query(UUID.class)
                .list());
    }

    private void publishFrontier(
            UUID serviceId,
            UUID indexedCommitId,
            long generation,
            int analysisContractVersion,
            String resolverSetVersion,
            String contentHash) {
        int published = jdbc.sql("""
                        UPDATE architecture_projection_frontier
                        SET completed_generation = :generation,
                            status = 'READY',
                            analysis_contract_version = :analysisVersion,
                            resolver_set_version = :resolverVersion,
                            projection_content_hash = :contentHash,
                            last_error = NULL,
                            completed_at = CURRENT_TIMESTAMP,
                            updated_at = CURRENT_TIMESTAMP
                        WHERE service_id = :serviceId
                          AND indexed_commit_id = :commitId
                          AND requested_generation = :generation
                          AND status = 'PENDING'
                        """)
                .param("generation", generation)
                .param("analysisVersion", analysisContractVersion)
                .param("resolverVersion", resolverSetVersion)
                .param("contentHash", contentHash)
                .param("serviceId", serviceId)
                .param("commitId", indexedCommitId)
                .update();
        if (published != 1) {
            throw new IllegalStateException("architecture projection frontier changed during publication");
        }
    }

    /**
     * Canonical resources are the only rows a publication shares with the
     * publications of other services, so they are the only rows two concurrent
     * publications can lock in conflicting orders. Upserting them ordered by id
     * gives every publication the same lock order and rules out the deadlock.
     */
    private void upsertResources(List<ResolvedInteraction> interactions) {
        Map<UUID, CanonicalResource> byId = new TreeMap<>();
        interactions.forEach(interaction ->
                byId.put(interaction.resource().id(), interaction.resource()));
        List<CanonicalResource> resources = List.copyOf(byId.values());
        int[][] counts = jdbcTemplate.batchUpdate(
                UPSERT_RESOURCE_SQL,
                resources,
                BATCH_SIZE,
                (statement, resource) -> {
                    statement.setObject(1, resource.id());
                    statement.setString(2, resource.kind().value());
                    statement.setString(3, resource.namespaceKey());
                    statement.setString(4, resource.canonicalKey());
                    statement.setString(5, resource.displayName());
                    statement.setString(6, json(resource.attributes()));
                });
        int resourceIndex = 0;
        for (int[] batch : counts) {
            for (int count : batch) {
                if (count != 1 && count != Statement.SUCCESS_NO_INFO) {
                    throw new IllegalStateException(
                            "deterministic canonical resource id collides with another identity: "
                                    + resources.get(resourceIndex).id());
                }
                resourceIndex++;
            }
        }
    }

    private void insertInteractions(
            UUID indexedCommitId, long generation, List<ResolvedInteraction> interactions) {
        jdbcTemplate.batchUpdate(
                INSERT_INTERACTION_SQL,
                interactions,
                BATCH_SIZE,
                (statement, interaction) -> {
                    statement.setObject(1, interaction.id());
                    statement.setObject(2, interaction.serviceId());
                    statement.setObject(3, indexedCommitId);
                    statement.setObject(4, interaction.resource().id());
                    statement.setString(5, interaction.interactionType());
                    statement.setString(6, interaction.status().name());
                    statement.setDouble(7, interaction.confidence());
                    statement.setString(8, interaction.stableKey());
                    statement.setLong(9, generation);
                    statement.setString(10, interaction.resolverName());
                    statement.setString(11, interaction.resolverVersion());
                    statement.setArray(
                            12,
                            statement.getConnection().createArrayOf(
                                    "text",
                                    interaction.requiredEvidenceRoles().stream().sorted()
                                            .toArray(String[]::new)));
                    statement.setString(13, json(interaction.attributes()));
                });
    }

    private void insertSupport(List<ResolvedInteraction> interactions) {
        List<SupportRow> evidence = new ArrayList<>();
        List<FactRow> facts = new ArrayList<>();
        for (ResolvedInteraction interaction : interactions) {
            for (InteractionSupport support : interaction.support()) {
                if (support.kind() == InteractionSupport.Kind.EVIDENCE) {
                    evidence.add(new SupportRow(interaction.id(), support.id(), support.role()));
                } else {
                    facts.add(new FactRow(interaction.id(), support));
                }
            }
        }
        jdbcTemplate.batchUpdate(INSERT_EVIDENCE_SUPPORT_SQL, evidence, BATCH_SIZE, (statement, row) -> {
            statement.setObject(1, row.interactionId());
            statement.setObject(2, row.supportId());
            statement.setString(3, row.role());
        });
        jdbcTemplate.batchUpdate("""
                INSERT INTO service_resource_interaction_fact (interaction_id, fact_kind, fact_id, support_role)
                VALUES (?, ?, ?, ?)
                ON CONFLICT DO NOTHING
                """, facts, BATCH_SIZE, (statement, row) -> {
            statement.setObject(1, row.interactionId());
            statement.setString(2, row.support().kind().name());
            statement.setObject(3, row.support().id());
            statement.setString(4, row.support().role());
        });
    }

    private static void validate(
            UUID serviceId, long generation, List<ResolvedInteraction> interactions) {
        if (serviceId == null || generation < 1 || interactions == null) {
            throw new IllegalArgumentException("projection publication identity is invalid");
        }
        Set<String> stableKeys = new HashSet<>();
        for (ResolvedInteraction interaction : interactions) {
            if (!serviceId.equals(interaction.serviceId())) {
                throw new IllegalArgumentException("interaction belongs to another service");
            }
            if (!stableKeys.add(interaction.stableKey())) {
                throw new IllegalArgumentException(
                        "duplicate interaction stable key: " + interaction.stableKey());
            }
        }
    }

    private String json(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("projection attributes are not JSON serializable", exception);
        }
    }

    private record PublishableFrontier(String contentHash, boolean reusableForCommit, OffsetDateTime awaitingSince) {}

    private record SupportRow(UUID interactionId, UUID supportId, String role) {}

    private record FactRow(UUID interactionId, InteractionSupport support) {}
}
