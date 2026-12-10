package kz.kazdream.archmind.analysis.java;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import kz.kazdream.archmind.indexing.application.AnalyzerPipeline;
import kz.kazdream.archmind.indexing.application.SourceTextFileAnalyzer;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import org.junit.jupiter.api.Test;

class SpringConfigurationFileAnalyzerTest {

    private static final UUID SERVICE_ID = UUID.fromString("10000000-0000-0000-0000-000000000001");
    private static final UUID REPOSITORY_ID = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final String COMMIT = "d".repeat(40);

    @Test
    void resolvesSafePropertiesAndNeverEmitsSecretValues() throws Exception {
        String content = fixture("analysis/events/application-analysis.yml");
        IndexingFileInput file = input("src/main/resources/application.yml", content);
        SpringConfigurationFileAnalyzer analyzer = new SpringConfigurationFileAnalyzer();

        var result = analyzer.analyze(file);
        var context = new AnalyzerPipeline(List.of(analyzer)).prepareContext(List.of(file));
        String serialized = result.toString() + context;

        assertThat(context.configurationProperties())
                .containsEntry("messaging.orders-topic", "orders.created")
                .containsEntry("messaging.orders-group", "order-indexer")
                .doesNotContainKeys(
                        "spring.datasource.password",
                        "packet-clickhouse.password",
                        "external.api-token");
        assertThat(serialized)
                .doesNotContain("unmistakable-db-secret-491")
                .doesNotContain("unmistakable-clickhouse-secret-772")
                .doesNotContain("unmistakable-api-token-928");
        assertThat(result.nodes())
                .anySatisfy(node -> {
                    if (node.displayName().equals("spring.datasource.password")) {
                        assertThat(node.attributesJson()).contains("REDACTED").doesNotContain("491");
                    }
                });
        assertThat(new SourceTextFileAnalyzer().analyze(file).chunks()).isEmpty();
    }

    @Test
    void usesOnlyNonSecretExistingKubernetesConfiguration() {
        String application = "messaging:\n  orders-topic: ${ORDERS_TOPIC:orders.default}\n";
        String deployment = """
                apiVersion: apps/v1
                kind: Deployment
                metadata:
                  name: orders
                spec:
                  template:
                    spec:
                      containers:
                        - name: orders
                          env:
                            - name: ORDERS_TOPIC
                              value: orders.from-k8s
                            - name: API_TOKEN
                              value: unmistakable-k8s-secret-115
                """;
        String secret = """
                ---
                apiVersion: v1
                kind: Secret
                metadata:
                  name: orders
                stringData:
                  token: unmistakable-k8s-secret-document-882
                """;
        SpringConfigurationFileAnalyzer analyzer = new SpringConfigurationFileAnalyzer();
        IndexingFileInput applicationFile = input("src/main/resources/application.yml", application);
        IndexingFileInput existingDeployment = input("deploy/k8s/orders.yaml", deployment + secret);

        var context = new AnalyzerPipeline(List.of(analyzer))
                .prepareContext(List.of(applicationFile, existingDeployment));
        String serialized = analyzer.analyze(existingDeployment).toString() + context;

        assertThat(context.configurationProperties())
                .containsEntry("messaging.orders-topic", "orders.from-k8s");
        assertThat(serialized).doesNotContain("unmistakable-k8s-secret-115");
        assertThat(serialized).doesNotContain("unmistakable-k8s-secret-document-882");
    }

    @Test
    void parsesApplicationPropertiesWithTheSameSecretPolicy() {
        String properties = """
                messaging.orders-topic=orders.properties
                spring.datasource.url=jdbc:postgresql://localhost:5432/orders
                spring.datasource.password=unmistakable-properties-secret-441
                external.url=${EXTERNAL_URL:https://api-user:unmistakable-url-secret-551@example.test/v1}
                """;
        SpringConfigurationFileAnalyzer analyzer = new SpringConfigurationFileAnalyzer();
        IndexingFileInput file = input("src/main/resources/application.properties", properties);

        var result = analyzer.analyze(file);
        var context = new AnalyzerPipeline(List.of(analyzer)).prepareContext(List.of(file));

        assertThat(context.configurationProperties())
                .containsEntry("messaging.orders-topic", "orders.properties")
                .doesNotContainKey("spring.datasource.password");
        assertThat(context.configurationProperties().get("external.url")).contains("REDACTED");
        assertThat(result.toString() + context)
                .doesNotContain("unmistakable-properties-secret-441")
                .doesNotContain("unmistakable-url-secret-551");
    }

    private static IndexingFileInput input(String path, String content) {
        return new IndexingFileInput(SERVICE_ID, REPOSITORY_ID, "main", path, COMMIT, content);
    }

    private static String fixture(String path) throws IOException {
        try (InputStream input = SpringConfigurationFileAnalyzerTest.class.getClassLoader().getResourceAsStream(path)) {
            if (input == null) {
                throw new IOException("missing fixture " + path);
            }
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
