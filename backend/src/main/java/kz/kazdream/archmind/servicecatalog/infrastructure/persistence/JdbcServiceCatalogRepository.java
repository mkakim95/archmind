package kz.kazdream.archmind.servicecatalog.infrastructure.persistence;

import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import kz.kazdream.archmind.servicecatalog.application.CatalogConflictException;
import kz.kazdream.archmind.servicecatalog.application.port.out.ServiceCatalogRepository;
import kz.kazdream.archmind.servicecatalog.domain.CatalogServiceConfiguration;
import kz.kazdream.archmind.servicecatalog.domain.IndexingStatus;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcServiceCatalogRepository implements ServiceCatalogRepository {

    private static final String SELECT_CONFIGURATION = """
            SELECT s.id,
                   r.id AS repository_id,
                   b.id AS indexed_branch_id,
                   s.stable_key AS service_key,
                   s.display_name AS service_name,
                   r.remote_uri AS repository_url,
                   c.provider,
                   c.provider_project_id,
                   b.name AS indexed_branch,
                   c.group_id,
                   c.language,
                   c.framework,
                   c.framework_version,
                   c.build_tool,
                   technology_commit.commit_sha AS technology_commit_sha,
                   (s.status = 'ACTIVE') AS active,
                   c.last_indexed_commit,
                   c.last_indexing_status,
                   c.created_at,
                   c.updated_at
            FROM service_catalog_entry c
            JOIN registered_service s ON s.id = c.service_id
            JOIN source_repository r ON r.id = c.repository_id
            JOIN repository_branch b ON b.id = c.indexed_branch_id
            LEFT JOIN indexed_commit technology_commit
              ON technology_commit.id = c.technology_profile_commit_id
            """;

    private final JdbcClient jdbc;
    private final CatalogSourceWriter sourceWriter;
    private final CatalogStatusWriter statusWriter;

    public JdbcServiceCatalogRepository(JdbcClient jdbc) {
        this(jdbc, new CatalogSourceWriter(jdbc), new CatalogStatusWriter(jdbc));
    }

    @Autowired
    JdbcServiceCatalogRepository(
            JdbcClient jdbc,
            CatalogSourceWriter sourceWriter,
            CatalogStatusWriter statusWriter) {
        this.jdbc = jdbc;
        this.sourceWriter = sourceWriter;
        this.statusWriter = statusWriter;
    }

    @Override
    public Optional<UUID> publishedCommitId(UUID serviceId) {
        return jdbc.sql("SELECT indexed_commit_id FROM published_service_revision WHERE service_id = :id")
                .param("id", serviceId).query(UUID.class).optional();
    }

    @Override
    public Optional<Attempt> latestAttempt(UUID serviceId) {
        return jdbc.sql("""
                SELECT j.status, i.commit_sha FROM service_catalog_entry c
                JOIN indexed_commit i ON i.branch_id = c.indexed_branch_id
                JOIN indexing_job j ON j.indexed_commit_id = i.id
                WHERE c.service_id = :id AND j.status <> 'SUPERSEDED'
                ORDER BY j.created_at DESC, j.id DESC LIMIT 1
                """).param("id", serviceId).query((rs, row) -> new Attempt(rs.getString(1), rs.getString(2))).optional();
    }

    @Override
    public CatalogServiceConfiguration create(CatalogServiceConfiguration configuration) {
        try {
            sourceWriter.create(configuration);
        } catch (DuplicateKeyException exception) {
            throw conflict(exception);
        }
        return findById(configuration.id()).orElseThrow();
    }

    @Override
    public void lockForUpdate(CatalogServiceConfiguration previous, boolean sourceChanged) {
        sourceWriter.lockForUpdate(previous, sourceChanged);
    }

    @Override
    public CatalogServiceConfiguration update(
            CatalogServiceConfiguration previous, CatalogServiceConfiguration configuration) {
        try {
            sourceWriter.update(previous, configuration);
        } catch (DuplicateKeyException exception) {
            throw conflict(exception);
        }
        return findById(configuration.id()).orElseThrow();
    }

    @Override
    public boolean deleteById(UUID serviceId) {
        return sourceWriter.deleteById(serviceId);
    }

    @Override
    public boolean recordIndexingStatus(
            UUID jobId,
            UUID serviceId,
            UUID branchId,
            IndexingStatus status,
            String commitSha,
            Instant recordedAt) {
        return statusWriter.record(jobId, serviceId, branchId, status, commitSha, recordedAt);
    }

    @Override
    public Optional<CatalogServiceConfiguration> findById(UUID serviceId) {
        return jdbc.sql(SELECT_CONFIGURATION + " WHERE c.service_id = :serviceId")
                .param("serviceId", serviceId)
                .query(CatalogJdbcMapper.CONFIGURATION)
                .optional();
    }

    @Override
    public List<CatalogServiceConfiguration> findAll() {
        return jdbc.sql(SELECT_CONFIGURATION + " ORDER BY lower(s.display_name), s.id")
                .query(CatalogJdbcMapper.CONFIGURATION)
                .list();
    }

    @Override
    public boolean existsByServiceKey(String serviceKey, UUID excludedServiceId) {
        String sql = """
                SELECT EXISTS (
                    SELECT 1 FROM registered_service s
                    JOIN service_catalog_entry c ON c.service_id = s.id
                    WHERE s.stable_key = :serviceKey
                      AND (CAST(:excludedServiceId AS uuid) IS NULL OR s.id <> :excludedServiceId)
                )
                """;
        return jdbc.sql(sql)
                .param("serviceKey", serviceKey)
                .param("excludedServiceId", excludedServiceId, Types.OTHER)
                .query(Boolean.class)
                .single();
    }

    @Override
    public boolean existsByProviderProject(
            SourceProvider provider, long providerProjectId, UUID excludedServiceId) {
        String sql = """
                SELECT EXISTS (
                    SELECT 1 FROM service_catalog_entry
                    WHERE provider = :provider
                      AND provider_project_id = :providerProjectId
                      AND (CAST(:excludedServiceId AS uuid) IS NULL OR service_id <> :excludedServiceId)
                )
                """;
        return jdbc.sql(sql)
                .param("provider", provider.name())
                .param("providerProjectId", providerProjectId)
                .param("excludedServiceId", excludedServiceId, Types.OTHER)
                .query(Boolean.class)
                .single();
    }

    @Override
    public Optional<CatalogServiceConfiguration> findActive(
            SourceProvider provider, long providerProjectId, String indexedBranch) {
        return jdbc.sql(SELECT_CONFIGURATION + """
                         WHERE c.provider = :provider
                           AND c.provider_project_id = :providerProjectId
                           AND b.name = :indexedBranch
                           AND b.status = 'ACTIVE'
                           AND s.status = 'ACTIVE'
                         """)
                .param("provider", provider.name())
                .param("providerProjectId", providerProjectId)
                .param("indexedBranch", indexedBranch)
                .query(CatalogJdbcMapper.CONFIGURATION)
                .optional();
    }

    private static CatalogConflictException conflict(DuplicateKeyException exception) {
        String message = exception.getMostSpecificCause().getMessage();
        if (message != null && message.contains("uq_registered_service_stable_key")) {
            return new CatalogConflictException(
                    "DUPLICATE_SERVICE_NAME", "A service with this name is already registered");
        }
        if (message != null && message.contains("uq_service_catalog_provider_project")) {
            return new CatalogConflictException(
                    "DUPLICATE_SOURCE_PROJECT", "This repository project is already registered");
        }
        return new CatalogConflictException(
                "DUPLICATE_CATALOG_CONFIGURATION",
                "The catalog configuration conflicts with an existing service");
    }
}
