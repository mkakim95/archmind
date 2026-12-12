package kz.kazdream.archmind.linking.infrastructure.persistence;

import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.ObjectMapper;

public final class ProjectionFixture {
    private ProjectionFixture() {}

    public static JdbcArchitectureProjectionStore store(DataSource source) {
        var jdbc = JdbcClient.create(source);
        return new JdbcArchitectureProjectionStore(jdbc, new JdbcTemplate(source),
                new ObjectMapper(), new CanonicalResourceOrphanCleaner(jdbc));
    }
}
