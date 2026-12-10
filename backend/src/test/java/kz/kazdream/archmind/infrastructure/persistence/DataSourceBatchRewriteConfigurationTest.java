package kz.kazdream.archmind.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

/**
 * Pins the driver property that lets indexing's JDBC batches collapse into multi-row inserts.
 *
 * <p>Nothing in the code refers to this key, so dropping or misspelling it costs no compile
 * error and no test failure elsewhere: indexing keeps working and quietly pays one statement
 * per row again. The property is only worth anything while it is spelled exactly this way and
 * reaches the pool, which is what this asserts.
 */
class DataSourceBatchRewriteConfigurationTest {

    @Test
    void theShippedConfigurationEnablesBatchInsertRewriting() throws IOException {
        Map<String, String> properties = bindShippedDataSourceProperties();

        assertThat(properties).containsEntry("reWriteBatchedInserts", "true");
    }

    private static Map<String, String> bindShippedDataSourceProperties() throws IOException {
        StandardEnvironment environment = new StandardEnvironment();
        for (PropertySource<?> source :
                new YamlPropertySourceLoader()
                        .load("application.yml", new ClassPathResource("application.yml"))) {
            environment.getPropertySources().addLast(source);
        }
        return Binder.get(environment)
                .bind(
                        "spring.datasource.hikari.data-source-properties",
                        Bindable.mapOf(String.class, String.class))
                .orElseThrow(() -> new AssertionError(
                        "application.yml declares no datasource driver properties"));
    }
}
