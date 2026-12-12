package kz.kazdream.archmind.linking.infrastructure.persistence;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import kz.kazdream.archmind.linking.application.port.out.ArchitectureLinkingFactQueryPort;
import kz.kazdream.archmind.linking.application.port.out.LinkingFactAccess;
import kz.kazdream.archmind.linking.domain.LinkingContext;
import kz.kazdream.archmind.linking.domain.LinkingFactBand;
import kz.kazdream.archmind.linking.domain.LinkingFactDetail;
import kz.kazdream.archmind.linking.domain.LinkingFacts;
import kz.kazdream.archmind.linking.domain.LinkingService;
import kz.kazdream.archmind.linking.domain.RequiredLinkingFacts;
import kz.kazdream.archmind.linking.infrastructure.persistence.LinkingFactReader.NodeRow;
import kz.kazdream.archmind.linking.infrastructure.persistence.LinkingFactReader.RelationRow;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Repository
@Transactional(readOnly = true)
public class JdbcArchitectureLinkingFactQueryAdapter implements ArchitectureLinkingFactQueryPort {

    private static final String OWN_NODES =
            "node.service_id = :serviceId AND node.node_type IN (:nodeTypes)";

    private static final String OWN_RELATIONS =
            "relation.service_id = :serviceId AND relation.relation_type IN (:relationTypes)";

    private static final String CATALOG_SQL = """
            SELECT service.id,
                   service.stable_key,
                   service.display_name,
                   repository.stable_key AS repository_key,
                   repository.display_name AS repository_name,
                   repository.remote_uri
            FROM registered_service service
            JOIN service_catalog_entry catalog ON catalog.service_id = service.id AND NOT catalog.deployment_only
            JOIN source_repository repository ON repository.id = catalog.repository_id
            WHERE service.status = 'ACTIVE'
              AND catalog.last_indexing_status = 'SUCCEEDED'
              AND (%s)
            ORDER BY service.id, repository.id
            """;

    private final JdbcClient jdbc;
    private final ObjectMapper objectMapper;

    public JdbcArchitectureLinkingFactQueryAdapter(JdbcClient jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    @Override
    public LinkingFactAccess open(
            UUID serviceId, UUID indexedCommitId, RequiredLinkingFacts required) {
        if (required == null) {
            throw new IllegalArgumentException("required linking facts must not be null");
        }
        String commitSha = jdbc.sql("""
                        SELECT commit_sha
                        FROM indexed_commit
                        WHERE id = :commitId AND service_id = :serviceId
                        """)
                .param("commitId", indexedCommitId)
                .param("serviceId", serviceId)
                .query(String.class)
                .optional()
                .orElseThrow(() -> new IllegalArgumentException(
                        "indexed commit does not belong to service"));
        LinkingFactReader reader = new LinkingFactReader(jdbc, objectMapper);
        LinkingContext context = new LinkingContext(
                serviceId,
                indexedCommitId,
                commitSha,
                services(serviceId, required.readsPeers()),
                ownFacts(reader, serviceId, required));
        return new LinkingFactAccess(
                context, new JdbcLinkingFactHydrator(reader, serviceId, required));
    }

    /**
     * Facts of the service being reconciled, read in one row query per fact kind
     * and materialized at the detail each type was declared at.
     */
    private static LinkingFacts ownFacts(
            LinkingFactReader reader, UUID serviceId, RequiredLinkingFacts required) {
        Set<String> nodeTypes = required.nodeTypes(LinkingFactBand.OWN);
        Set<String> relationTypes = required.relationTypes(LinkingFactBand.OWN);
        List<NodeRow> nodeRows = nodeTypes.isEmpty()
                ? List.of()
                : reader.nodes(OWN_NODES, statement -> statement
                        .param("serviceId", serviceId)
                        .param("nodeTypes", nodeTypes));
        List<RelationRow> relationRows = relationTypes.isEmpty()
                ? List.of()
                : reader.relations(OWN_RELATIONS, statement -> statement
                        .param("serviceId", serviceId)
                        .param("relationTypes", relationTypes));
        Predicate<NodeRow> fullNode = row ->
                required.nodeRequirement(row.type()).detail(LinkingFactBand.OWN)
                        == LinkingFactDetail.FULL;
        Predicate<RelationRow> fullRelation = row ->
                required.relationRequirement(row.type()).detail(LinkingFactBand.OWN)
                        == LinkingFactDetail.FULL;
        return reader.assemble(
                nodeRows.stream().filter(fullNode).toList(),
                nodeRows.stream().filter(fullNode.negate()).toList(),
                relationRows.stream().filter(fullRelation).toList(),
                relationRows.stream().filter(fullRelation.negate()).toList());
    }

    /**
     * The catalog is read installation-wide only when a declaration reaches past
     * the reconciled service, because recognizing another service by name is the
     * only reason to know that it exists.
     */
    private List<LinkingService> services(UUID serviceId, boolean readsPeers) {
        String sql = CATALOG_SQL.formatted(readsPeers ? "TRUE" : "service.id = :serviceId");
        JdbcClient.StatementSpec statement = jdbc.sql(sql);
        if (!readsPeers) {
            statement = statement.param("serviceId", serviceId);
        }
        List<ServiceAliasRow> rows = statement
                .query((rs, rowNumber) -> new ServiceAliasRow(
                        rs.getObject("id", UUID.class),
                        rs.getString("stable_key"),
                        rs.getString("display_name"),
                        rs.getString("repository_key"),
                        rs.getString("repository_name"),
                        rs.getString("remote_uri")))
                .list();
        Map<UUID, ServiceMaterial> services = new LinkedHashMap<>();
        for (ServiceAliasRow row : rows) {
            ServiceMaterial material = services.computeIfAbsent(
                    row.id(),
                    ignored -> new ServiceMaterial(
                            row.id(), row.stableKey(), row.displayName(), new LinkedHashSet<>()));
            material.aliases().add(row.stableKey());
            material.aliases().add(row.displayName());
            material.aliases().add(row.repositoryKey());
            material.aliases().add(row.repositoryName());
            material.aliases().add(repositoryPathName(row.remoteUri()));
        }
        return services.values().stream()
                .map(material -> new LinkingService(
                        material.id(),
                        material.stableKey(),
                        material.displayName(),
                        material.aliases().stream()
                                .filter(value -> value != null && !value.isBlank())
                                .collect(Collectors.toCollection(LinkedHashSet::new))))
                .toList();
    }

    private static String repositoryPathName(String remoteUri) {
        if (remoteUri == null || remoteUri.isBlank()) {
            return null;
        }
        String normalized = remoteUri.replace('\\', '/');
        int slash = normalized.lastIndexOf('/');
        String name = slash < 0 ? normalized : normalized.substring(slash + 1);
        return name.endsWith(".git") ? name.substring(0, name.length() - 4) : name;
    }

    private record ServiceAliasRow(
            UUID id,
            String stableKey,
            String displayName,
            String repositoryKey,
            String repositoryName,
            String remoteUri) {}

    private record ServiceMaterial(
            UUID id, String stableKey, String displayName, Set<String> aliases) {}
}
