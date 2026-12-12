package kz.kazdream.archmind.environment.infrastructure.persistence;

import java.util.List;
import java.util.UUID;
import kz.kazdream.archmind.environment.application.BindingResolver;
import kz.kazdream.archmind.environment.application.port.out.SelectorValidator;
import kz.kazdream.archmind.environment.domain.Binding;
import kz.kazdream.archmind.environment.domain.InputRevision;
import kz.kazdream.archmind.environment.infrastructure.EnvironmentProperties;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Repository
public class JdbcBindingStore implements BindingResolver.Inputs {
    private final JdbcClient jdbc;
    private final EnvironmentProperties properties;
    private static final ObjectMapper JSON = new ObjectMapper();

    public JdbcBindingStore(JdbcClient jdbc, EnvironmentProperties properties, List<SelectorValidator> validators) {
        this.jdbc = jdbc;
        this.properties = properties;
        for (var binding : bindings()) {
            var adapters = validators.stream().filter(v -> v.supports(binding.capability())).toList();
            if (adapters.size() != 1) throw new IllegalArgumentException("Expected one selector validator");
            adapters.getFirst().validate(binding);
        }
    }

    /** Keep missing sources visible to the coverage calculation. */
    public List<Binding> bindings() {
        return properties.enabled() ? properties.bindings() : List.of();
    }

    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void synchronize() {
        if (!properties.enabled()) return;
        var approved = bindings().stream().filter(this::registered).toList();
        var digests = approved.stream().map(Binding::digest).toList();
        if (digests.isEmpty()) {
            jdbc.sql("DELETE FROM environment_binding").update();
            return;
        }
        jdbc.sql("DELETE FROM environment_binding WHERE configuration_digest NOT IN (:digests)")
                .param("digests", digests).update();
        for (var b : approved) {
            jdbc.sql("""
                    INSERT INTO environment_binding(id, environment, application_service_id, application_repository_id,
                        deployment_service_id, deployment_repository_id, capability, selectors, configuration_digest)
                    VALUES (?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb), ?)
                    ON CONFLICT (id) DO NOTHING
                    """).params(b.id(), b.environment(), b.applicationService(), b.applicationRepo(),
                            b.deploymentService(), b.deploymentRepo(), b.capability(),
                            JSON.writeValueAsString(b.selectors()), b.digest()).update();
        }
    }

    private boolean registered(Binding b) {
        return jdbc.sql("""
                SELECT c.repository_id, c.provider, c.provider_project_id
                FROM service_catalog_entry c
                JOIN registered_service s ON s.id = c.service_id AND s.status = 'ACTIVE'
                JOIN source_repository r ON r.id = c.repository_id AND r.status = 'REGISTERED'
                WHERE (c.service_id, c.repository_id) IN ((?, ?), (?, ?))
                """).params(b.applicationService(), b.applicationRepo(), b.deploymentService(), b.deploymentRepo())
                .query((rs, row) -> properties.deploymentOnly(SourceProvider.of(rs.getString("provider")),
                        rs.getLong("provider_project_id")) == b.deploymentRepo().equals(rs.getObject("repository_id")))
                .list().equals(List.of(true, true));
    }

    @Override
    public List<InputRevision> published(Binding binding) {
        if (!bindings().contains(binding)) return List.of();
        var pair = jdbc.sql("""
                SELECT p.repository_id, p.indexed_branch_id, i.commit_sha, p.publication_generation,
                       c.provider, c.provider_project_id, p.repository_id = b.deployment_repository_id AS deployment
                FROM environment_binding b
                JOIN published_service_revision p ON (p.service_id, p.repository_id) IN (
                    (b.application_service_id, b.application_repository_id),
                    (b.deployment_service_id, b.deployment_repository_id))
                JOIN service_catalog_entry c ON c.repository_id = p.repository_id
                JOIN indexed_commit i ON i.id = p.indexed_commit_id
                JOIN repository_branch branch ON branch.id = p.indexed_branch_id AND branch.status = 'ACTIVE'
                WHERE b.id = ? AND b.configuration_digest = ?
                  AND c.deployment_only = (p.repository_id = b.deployment_repository_id)
                ORDER BY deployment
                """).params(binding.id(), binding.digest()).query((rs, row) -> {
                    if (properties.deploymentOnly(SourceProvider.of(rs.getString("provider")),
                            rs.getLong("provider_project_id")) != rs.getBoolean("deployment")) {
                        throw new BindingResolver.IncompleteInput();
                    }
                    return new InputRevision(rs.getObject("repository_id", UUID.class),
                            rs.getObject("indexed_branch_id", UUID.class), rs.getString("commit_sha"),
                            rs.getLong("publication_generation"));
                }).list();
        return pair;
    }
}
