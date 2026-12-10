package kz.kazdream.archmind.support;

import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

public final class TestPostgresContainerFactory {

    private static final DockerImageName IMAGE =
            DockerImageName.parse("pgvector/pgvector:0.8.5-pg18")
                    .asCompatibleSubstituteFor("postgres");

    private TestPostgresContainerFactory() {}

    /** Returns a new container for the calling test class; containers are never shared globally. */
    public static PostgreSQLContainer<?> create() {
        return new PostgreSQLContainer<>(IMAGE)
                .withDatabaseName("archmind")
                .withUsername("archmind")
                .withPassword("archmind");
    }
}
