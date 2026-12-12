package kz.kazdream.archmind.servicecatalog.infrastructure.persistence;

import java.nio.charset.StandardCharsets;
import java.sql.Types;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import kz.kazdream.archmind.environment.infrastructure.EnvironmentProperties;
import kz.kazdream.archmind.servicecatalog.application.CatalogConflictException;
import kz.kazdream.archmind.servicecatalog.domain.CatalogServiceConfiguration;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
final class CatalogSourceWriter {

    private final JdbcClient jdbc;
    private final EnvironmentProperties properties;

    CatalogSourceWriter(JdbcClient jdbc) {
        this(jdbc, new EnvironmentProperties(false, null, null));
    }

    @Autowired
    CatalogSourceWriter(JdbcClient jdbc, EnvironmentProperties properties) {
        this.properties = properties;
        this.jdbc = jdbc;
    }

    void create(CatalogServiceConfiguration configuration) {
        insertService(configuration);
        insertRepository(
                configuration.repositoryId(),
                configuration,
                configuration.createdAt(),
                configuration.updatedAt());
        insertBranch(
                configuration.indexedBranchId(),
                configuration.repositoryId(),
                configuration.indexedBranch(),
                configuration.createdAt(),
                configuration.updatedAt());
        insertCatalogEntry(configuration);
    }

    void lockForUpdate(CatalogServiceConfiguration previous, boolean sourceChanged) {
        LockedCatalogSource current = jdbc.sql("""
                        SELECT catalog.repository_id,
                               catalog.indexed_branch_id,
                               registered.status AS service_status
                        FROM service_catalog_entry catalog
                        JOIN registered_service registered
                          ON registered.id = catalog.service_id
                        JOIN source_repository repository
                          ON repository.id = catalog.repository_id
                        WHERE catalog.service_id = :serviceId
                        FOR NO KEY UPDATE OF catalog, registered, repository
                        """)
                .param("serviceId", previous.id())
                .query((resultSet, rowNumber) -> new LockedCatalogSource(
                        resultSet.getObject("repository_id", UUID.class),
                        resultSet.getObject("indexed_branch_id", UUID.class),
                        resultSet.getString("service_status")))
                .single();
        if (!current.repositoryId().equals(previous.repositoryId())
                || !current.branchId().equals(previous.indexedBranchId())) {
            throw new CatalogConflictException(
                    "CATALOG_CHANGED", "The service source changed while the update was in progress");
        }
        if (sourceChanged && current.active()) {
            throw CatalogConflictException.sourceChangeRequiresDeactivation();
        }
        jdbc.sql("""
                        SELECT id
                        FROM repository_branch
                        WHERE id = :branchId AND repository_id = :repositoryId
                        FOR UPDATE
                        """)
                .param("branchId", previous.indexedBranchId())
                .param("repositoryId", previous.repositoryId())
                .query(UUID.class)
                .single();
    }

    void update(
            CatalogServiceConfiguration previous, CatalogServiceConfiguration configuration) {
        boolean sourceChanged = sourceChanged(previous, configuration);
        boolean repositoryChanged = !previous.repositoryId().equals(configuration.repositoryId());
        UUID effectiveRepositoryId = configuration.repositoryId();
        UUID effectiveBranchId = configuration.indexedBranchId();

        if (repositoryChanged) {
            effectiveRepositoryId = upsertRepository(configuration);
            effectiveBranchId = upsertBranch(effectiveRepositoryId, configuration);
        } else if (!previous.indexedBranchId().equals(configuration.indexedBranchId())) {
            effectiveBranchId = upsertBranch(configuration.repositoryId(), configuration);
        }

        if (sourceChanged) {
            clearBranchFrontier(
                    effectiveRepositoryId, effectiveBranchId, configuration.updatedAt());
        }

        updateService(configuration);
        if (!repositoryChanged) {
            updateCurrentRepository(configuration);
        }
        updateCatalogEntry(
                configuration,
                effectiveRepositoryId,
                effectiveBranchId,
                sourceChanged);

        if (!previous.indexedBranchId().equals(configuration.indexedBranchId())) {
            retireBranch(previous, configuration.updatedAt());
        }
        if (repositoryChanged) {
            disableRepository(previous, configuration.updatedAt());
        }
    }

    boolean deleteById(UUID serviceId) {
        return jdbc.sql("DELETE FROM registered_service WHERE id = :serviceId")
                .param("serviceId", serviceId)
                .update() == 1;
    }

    private void insertService(CatalogServiceConfiguration configuration) {
        jdbc.sql("""
                        INSERT INTO registered_service (
                            id, stable_key, display_name, status, created_at, updated_at
                        ) VALUES (
                            :id, :stableKey, :displayName, :status, :createdAt, :updatedAt
                        )
                        """)
                .param("id", configuration.id())
                .param("stableKey", configuration.serviceKey())
                .param("displayName", configuration.name())
                .param("status", configuration.active() ? "ACTIVE" : "DISABLED")
                .param("createdAt", CatalogJdbcMapper.databaseTime(configuration.createdAt()))
                .param("updatedAt", CatalogJdbcMapper.databaseTime(configuration.updatedAt()))
                .update();
    }

    private void updateService(CatalogServiceConfiguration configuration) {
        jdbc.sql("""
                        UPDATE registered_service
                        SET stable_key = :stableKey,
                            display_name = :displayName,
                            status = :status,
                            updated_at = :updatedAt
                        WHERE id = :id
                        """)
                .param("stableKey", configuration.serviceKey())
                .param("displayName", configuration.name())
                .param("status", configuration.active() ? "ACTIVE" : "DISABLED")
                .param("updatedAt", CatalogJdbcMapper.databaseTime(configuration.updatedAt()))
                .param("id", configuration.id())
                .update();
    }

    private UUID upsertRepository(CatalogServiceConfiguration configuration) {
        Optional<UUID> existingRepositoryId = jdbc.sql("""
                        SELECT id FROM source_repository
                        WHERE service_id = :serviceId AND stable_key = :stableKey
                        """)
                .param("serviceId", configuration.id())
                .param("stableKey", repositoryKey(configuration))
                .query(UUID.class)
                .optional();
        if (existingRepositoryId.isPresent()) {
            UUID repositoryId = existingRepositoryId.get();
            reactivateRepository(repositoryId, configuration);
            return repositoryId;
        }
        insertRepository(
                configuration.repositoryId(),
                configuration,
                configuration.updatedAt(),
                configuration.updatedAt());
        return configuration.repositoryId();
    }

    private void insertRepository(
            UUID repositoryId,
            CatalogServiceConfiguration configuration,
            Instant createdAt,
            Instant updatedAt) {
        jdbc.sql("""
                        INSERT INTO source_repository (
                            id, service_id, stable_key, display_name, provider, remote_uri,
                            status, created_at, updated_at
                        ) VALUES (
                            :id, :serviceId, :stableKey, :displayName, :provider, :remoteUri,
                            'REGISTERED', :createdAt, :updatedAt
                        )
                        """)
                .param("id", repositoryId)
                .param("serviceId", configuration.id())
                .param("stableKey", repositoryKey(configuration))
                .param("displayName", configuration.name())
                .param("provider", configuration.provider().name())
                .param("remoteUri", configuration.repositoryUrl())
                .param("createdAt", CatalogJdbcMapper.databaseTime(createdAt))
                .param("updatedAt", CatalogJdbcMapper.databaseTime(updatedAt))
                .update();
    }

    private void reactivateRepository(
            UUID repositoryId, CatalogServiceConfiguration configuration) {
        jdbc.sql("""
                        UPDATE source_repository
                        SET display_name = :displayName,
                            provider = :provider,
                            remote_uri = :remoteUri,
                            status = 'REGISTERED',
                            updated_at = :updatedAt
                        WHERE id = :id AND service_id = :serviceId
                        """)
                .param("displayName", configuration.name())
                .param("provider", configuration.provider().name())
                .param("remoteUri", configuration.repositoryUrl())
                .param("updatedAt", CatalogJdbcMapper.databaseTime(configuration.updatedAt()))
                .param("id", repositoryId)
                .param("serviceId", configuration.id())
                .update();
    }

    private void updateCurrentRepository(CatalogServiceConfiguration configuration) {
        jdbc.sql("""
                        UPDATE source_repository
                        SET stable_key = :stableKey,
                            display_name = :displayName,
                            provider = :provider,
                            remote_uri = :remoteUri,
                            updated_at = :updatedAt
                        WHERE id = :id AND service_id = :serviceId
                        """)
                .param("stableKey", repositoryKey(configuration))
                .param("displayName", configuration.name())
                .param("provider", configuration.provider().name())
                .param("remoteUri", configuration.repositoryUrl())
                .param("updatedAt", CatalogJdbcMapper.databaseTime(configuration.updatedAt()))
                .param("id", configuration.repositoryId())
                .param("serviceId", configuration.id())
                .update();
    }

    private UUID upsertBranch(
            UUID repositoryId, CatalogServiceConfiguration configuration) {
        Optional<UUID> existingBranchId = jdbc.sql("""
                        SELECT id FROM repository_branch
                        WHERE repository_id = :repositoryId AND name = :name
                        """)
                .param("repositoryId", repositoryId)
                .param("name", configuration.indexedBranch())
                .query(UUID.class)
                .optional();
        if (existingBranchId.isPresent()) {
            UUID branchId = existingBranchId.get();
            reactivateBranch(repositoryId, branchId, configuration.updatedAt());
            return branchId;
        }
        insertBranch(
                configuration.indexedBranchId(),
                repositoryId,
                configuration.indexedBranch(),
                configuration.updatedAt(),
                configuration.updatedAt());
        return configuration.indexedBranchId();
    }

    private void insertBranch(
            UUID branchId,
            UUID repositoryId,
            String branchName,
            Instant createdAt,
            Instant updatedAt) {
        jdbc.sql("""
                        INSERT INTO repository_branch (
                            id, repository_id, name, status, created_at, updated_at
                        ) VALUES (
                            :id, :repositoryId, :name, 'ACTIVE', :createdAt, :updatedAt
                        )
                        """)
                .param("id", branchId)
                .param("repositoryId", repositoryId)
                .param("name", branchName)
                .param("createdAt", CatalogJdbcMapper.databaseTime(createdAt))
                .param("updatedAt", CatalogJdbcMapper.databaseTime(updatedAt))
                .update();
    }

    private void reactivateBranch(UUID repositoryId, UUID branchId, Instant updatedAt) {
        jdbc.sql("""
                        UPDATE repository_branch
                        SET status = 'ACTIVE', updated_at = :updatedAt
                        WHERE id = :branchId AND repository_id = :repositoryId
                        """)
                .param("updatedAt", CatalogJdbcMapper.databaseTime(updatedAt))
                .param("branchId", branchId)
                .param("repositoryId", repositoryId)
                .update();
    }

    private void clearBranchFrontier(
            UUID repositoryId, UUID branchId, Instant updatedAt) {
        jdbc.sql("""
                        UPDATE repository_branch
                        SET head_commit_sha = NULL,
                            updated_at = :updatedAt
                        WHERE id = :branchId AND repository_id = :repositoryId
                        """)
                .param("updatedAt", CatalogJdbcMapper.databaseTime(updatedAt))
                .param("branchId", branchId)
                .param("repositoryId", repositoryId)
                .update();
    }

    private void insertCatalogEntry(CatalogServiceConfiguration configuration) {
        jdbc.sql("""
                        INSERT INTO service_catalog_entry (
                            service_id, repository_id, indexed_branch_id,
                            provider, provider_project_id, group_id, deployment_only,
                            language, framework, framework_version, build_tool,
                            technology_profile_commit_id,
                            last_indexed_commit, last_indexing_status,
                            created_at, updated_at
                        ) VALUES (
                            :serviceId, :repositoryId, :branchId,
                            :provider, :providerProjectId, :groupId, :deploymentOnly,
                            :language, :framework, :frameworkVersion, :buildTool,
                            NULL,
                            :lastIndexedCommit, :lastIndexingStatus,
                            :createdAt, :updatedAt
                        )
                        """)
                .param("serviceId", configuration.id())
                .param("repositoryId", configuration.repositoryId())
                .param("branchId", configuration.indexedBranchId())
                .param("provider", configuration.provider().name())
                .param("providerProjectId", configuration.providerProjectId())
                .param("groupId", configuration.groupId(), Types.OTHER)
                .param("deploymentOnly", properties.deploymentOnly(configuration.provider(), configuration.providerProjectId()))
                .param("language", configuration.detectedTechnology().language(), Types.VARCHAR)
                .param("framework", configuration.detectedTechnology().framework(), Types.VARCHAR)
                .param(
                        "frameworkVersion",
                        configuration.detectedTechnology().frameworkVersion(),
                        Types.VARCHAR)
                .param("buildTool", configuration.detectedTechnology().buildTool(), Types.VARCHAR)
                .param("lastIndexedCommit", configuration.lastIndexedCommit(), Types.VARCHAR)
                .param("lastIndexingStatus", configuration.lastIndexingStatus().name())
                .param("createdAt", CatalogJdbcMapper.databaseTime(configuration.createdAt()))
                .param("updatedAt", CatalogJdbcMapper.databaseTime(configuration.updatedAt()))
                .update();
    }

    private void updateCatalogEntry(
            CatalogServiceConfiguration configuration,
            UUID repositoryId,
            UUID branchId,
            boolean sourceChanged) {
        jdbc.sql("""
                        UPDATE service_catalog_entry
                        SET repository_id = :repositoryId,
                            indexed_branch_id = :branchId,
                            provider = :provider,
                            provider_project_id = :providerProjectId,
                            group_id = :groupId,
                            deployment_only = :deploymentOnly,
                            language = CASE WHEN :sourceChanged THEN :language ELSE language END,
                            framework = CASE WHEN :sourceChanged THEN :framework ELSE framework END,
                            framework_version = CASE WHEN :sourceChanged THEN :frameworkVersion ELSE framework_version END,
                            build_tool = CASE WHEN :sourceChanged THEN :buildTool ELSE build_tool END,
                            publication_generation = publication_generation + CASE WHEN :sourceChanged THEN 1 ELSE 0 END,
                            technology_profile_commit_id = CASE
                                WHEN :sourceChanged THEN NULL
                                ELSE technology_profile_commit_id
                            END,
                            last_indexed_commit = CASE WHEN :sourceChanged THEN :lastIndexedCommit ELSE last_indexed_commit END,
                            last_indexing_status = CASE WHEN :sourceChanged THEN :lastIndexingStatus ELSE last_indexing_status END,
                            updated_at = :updatedAt
                        WHERE service_id = :serviceId
                        """)
                .param("repositoryId", repositoryId)
                .param("branchId", branchId)
                .param("provider", configuration.provider().name())
                .param("providerProjectId", configuration.providerProjectId())
                .param("groupId", configuration.groupId(), Types.OTHER)
                .param("deploymentOnly", properties.deploymentOnly(configuration.provider(), configuration.providerProjectId()))
                .param("language", configuration.detectedTechnology().language(), Types.VARCHAR)
                .param("framework", configuration.detectedTechnology().framework(), Types.VARCHAR)
                .param(
                        "frameworkVersion",
                        configuration.detectedTechnology().frameworkVersion(),
                        Types.VARCHAR)
                .param("buildTool", configuration.detectedTechnology().buildTool(), Types.VARCHAR)
                .param("sourceChanged", sourceChanged)
                .param("lastIndexedCommit", configuration.lastIndexedCommit(), Types.VARCHAR)
                .param("lastIndexingStatus", configuration.lastIndexingStatus().name())
                .param("updatedAt", CatalogJdbcMapper.databaseTime(configuration.updatedAt()))
                .param("serviceId", configuration.id())
                .update();
    }

    private void retireBranch(CatalogServiceConfiguration previous, Instant updatedAt) {
        jdbc.sql("""
                        UPDATE repository_branch
                        SET status = 'RETIRED', updated_at = :updatedAt
                        WHERE id = :branchId AND repository_id = :repositoryId
                        """)
                .param("updatedAt", CatalogJdbcMapper.databaseTime(updatedAt))
                .param("branchId", previous.indexedBranchId())
                .param("repositoryId", previous.repositoryId())
                .update();
    }

    private void disableRepository(CatalogServiceConfiguration previous, Instant updatedAt) {
        jdbc.sql("""
                        UPDATE source_repository
                        SET status = 'DISABLED', updated_at = :updatedAt
                        WHERE id = :repositoryId AND service_id = :serviceId
                        """)
                .param("updatedAt", CatalogJdbcMapper.databaseTime(updatedAt))
                .param("repositoryId", previous.repositoryId())
                .param("serviceId", previous.id())
                .update();
    }

    private static boolean sourceChanged(
            CatalogServiceConfiguration previous, CatalogServiceConfiguration configuration) {
        return previous.provider() != configuration.provider()
                || previous.providerProjectId() != configuration.providerProjectId()
                || !previous.repositoryUrl().equals(configuration.repositoryUrl())
                || !previous.indexedBranch().equals(configuration.indexedBranch());
    }

    private static String repositoryKey(CatalogServiceConfiguration configuration) {
        return repositoryKey(
                configuration.provider(),
                configuration.providerProjectId(),
                configuration.repositoryUrl());
    }

    private static String repositoryKey(
            SourceProvider provider, long projectId, String repositoryUrl) {
        UUID urlIdentity = UUID.nameUUIDFromBytes(repositoryUrl.getBytes(StandardCharsets.UTF_8));
        return provider.identifier() + ":" + projectId + ":" + urlIdentity;
    }

    private record LockedCatalogSource(UUID repositoryId, UUID branchId, String serviceStatus) {

        private boolean active() {
            return "ACTIVE".equals(serviceStatus);
        }
    }
}
