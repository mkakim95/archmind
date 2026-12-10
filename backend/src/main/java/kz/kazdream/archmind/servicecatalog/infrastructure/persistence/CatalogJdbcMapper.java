package kz.kazdream.archmind.servicecatalog.infrastructure.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import kz.kazdream.archmind.servicecatalog.domain.CatalogServiceConfiguration;
import kz.kazdream.archmind.servicecatalog.domain.DetectedTechnologyProfile;
import kz.kazdream.archmind.servicecatalog.domain.IndexingStatus;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.springframework.jdbc.core.RowMapper;

final class CatalogJdbcMapper {

    static final RowMapper<CatalogServiceConfiguration> CONFIGURATION =
            CatalogJdbcMapper::mapConfiguration;

    private CatalogJdbcMapper() {}

    static OffsetDateTime databaseTime(Instant value) {
        return value.atOffset(ZoneOffset.UTC);
    }

    private static CatalogServiceConfiguration mapConfiguration(
            ResultSet resultSet, int rowNumber) throws SQLException {
        return new CatalogServiceConfiguration(
                resultSet.getObject("id", UUID.class),
                resultSet.getObject("repository_id", UUID.class),
                resultSet.getObject("indexed_branch_id", UUID.class),
                resultSet.getString("service_key"),
                resultSet.getString("service_name"),
                SourceProvider.valueOf(resultSet.getString("provider")),
                resultSet.getString("repository_url"),
                resultSet.getLong("provider_project_id"),
                resultSet.getString("indexed_branch"),
                resultSet.getObject("group_id", UUID.class),
                new DetectedTechnologyProfile(
                        resultSet.getString("language"),
                        resultSet.getString("framework"),
                        resultSet.getString("framework_version"),
                        resultSet.getString("build_tool"),
                        resultSet.getString("technology_commit_sha")),
                resultSet.getBoolean("active"),
                resultSet.getString("last_indexed_commit"),
                IndexingStatus.valueOf(resultSet.getString("last_indexing_status")),
                resultSet.getObject("created_at", OffsetDateTime.class).toInstant(),
                resultSet.getObject("updated_at", OffsetDateTime.class).toInstant());
    }
}
