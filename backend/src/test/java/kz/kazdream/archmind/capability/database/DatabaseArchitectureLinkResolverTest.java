package kz.kazdream.archmind.capability.database;

import static kz.kazdream.archmind.capability.TestLinkingFacts.context;
import static kz.kazdream.archmind.capability.TestLinkingFacts.declared;
import static kz.kazdream.archmind.capability.TestLinkingFacts.evidence;
import static kz.kazdream.archmind.capability.TestLinkingFacts.id;
import static kz.kazdream.archmind.capability.TestLinkingFacts.node;
import static kz.kazdream.archmind.capability.TestLinkingFacts.relation;
import static kz.kazdream.archmind.capability.TestLinkingFacts.resolvedInteractions;
import static kz.kazdream.archmind.capability.TestLinkingFacts.service;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import kz.kazdream.archmind.linking.domain.InteractionStatus;
import kz.kazdream.archmind.linking.domain.LinkingContext;
import kz.kazdream.archmind.linking.domain.LinkingEvidence;
import kz.kazdream.archmind.linking.domain.LinkingNode;
import kz.kazdream.archmind.linking.domain.LinkingRelation;
import kz.kazdream.archmind.linking.domain.ResolvedInteraction;
import org.junit.jupiter.api.Test;

class DatabaseArchitectureLinkResolverTest {

    private final DatabaseArchitectureLinkResolver resolver =
            new DatabaseArchitectureLinkResolver();

    @Test
    void confirmsOnlyQualifiedTablesWithPhysicalDatabaseEvidence() {
        ResolvedInteraction qualified = resolve(
                id("qualified"), "jdbc:postgresql://db.internal/tenant", true);
        ResolvedInteraction unqualified = resolve(
                id("unqualified"), "jdbc:postgresql://db.internal/tenant", false);

        assertThat(qualified.status()).isEqualTo(InteractionStatus.CONFIRMED);
        assertThat(qualified.confidence()).isEqualTo(1.0);
        assertThat(unqualified.status()).isEqualTo(InteractionStatus.PROBABLE);
        assertThat(unqualified.confidence()).isEqualTo(0.65);
    }

    @Test
    void distinguishesEqualQualifiedTablesInDifferentDatabases() {
        ResolvedInteraction first = resolve(
                id("database-one"), "jdbc:postgresql://one.internal/tenant", true);
        ResolvedInteraction second = resolve(
                id("database-two"), "jdbc:postgresql://two.internal/tenant", true);

        assertThat(first.resource().canonicalKey()).isEqualTo(second.resource().canonicalKey());
        assertThat(first.resource().id()).isNotEqualTo(second.resource().id());
    }

    @Test
    void resolvesTheSameInteractionsFromOnlyTheFactTypesItDeclared() {
        UUID serviceId = id("declaration");
        LinkingContext stored = withUndeclaredFacts(
                serviceId, "jdbc:postgresql://db.internal/tenant", true);
        LinkingContext declaredOnly = declared(stored, resolver.requiredFacts());

        assertThat(declaredOnly.nodes()).hasSizeLessThan(stored.nodes().size());
        assertThat(declaredOnly.relations()).hasSizeLessThan(stored.relations().size());
        assertThat(resolvedInteractions(resolver, stored)).isNotEmpty();
        assertThat(resolvedInteractions(resolver, declaredOnly))
                .containsExactlyElementsOf(resolvedInteractions(resolver, stored));
    }

    /** Adds a neighbouring service and fact types other capabilities declare. */
    private LinkingContext withUndeclaredFacts(
            UUID serviceId, String jdbcUrl, boolean qualified) {
        LinkingContext own = storedFacts(serviceId, jdbcUrl, qualified);
        UUID neighbourId = id("neighbour:" + serviceId);
        LinkingContext neighbour = storedFacts(neighbourId, jdbcUrl, qualified);
        List<LinkingNode> nodes = new java.util.ArrayList<>(own.nodes());
        nodes.addAll(neighbour.nodes());
        nodes.add(node(
                serviceId,
                "topic",
                "KAFKA_TOPIC",
                Map.of("topic", "arbitrary.events"),
                evidence(serviceId, "topic")));
        List<LinkingRelation> relations = new java.util.ArrayList<>(own.relations());
        relations.addAll(neighbour.relations());
        return context(
                serviceId,
                List.of(
                        service(serviceId, "Arbitrary", "arbitrary"),
                        service(neighbourId, "Neighbour", "neighbour")),
                nodes,
                relations);
    }

    private ResolvedInteraction resolve(UUID serviceId, String jdbcUrl, boolean qualified) {
        LinkingContext context = storedFacts(serviceId, jdbcUrl, qualified);
        return resolvedInteractions(resolver, context).getFirst();
    }

    private static LinkingContext storedFacts(
            UUID serviceId, String jdbcUrl, boolean qualified) {
        String namespace = DatabaseNamespace.fromJdbcUrl(jdbcUrl).orElseThrow();
        LinkingEvidence configurationEvidence = evidence(serviceId, "database-configuration");
        LinkingEvidence queryEvidence = evidence(serviceId, "database-query");
        LinkingNode configuration = node(
                serviceId,
                "database-configuration",
                "CODE_SYMBOL",
                Map.of(
                        "kind", "CONFIGURATION_PROPERTY",
                        "key", "datasource.primary.url",
                        "resolvedValue", jdbcUrl),
                configurationEvidence);
        Map<String, Object> tableAttributes = new java.util.LinkedHashMap<>();
        tableAttributes.put("databaseType", "POSTGRESQL");
        tableAttributes.put("database", "tenant");
        tableAttributes.put("schema", qualified ? "tenant_schema" : null);
        tableAttributes.put("table", "asset_record");
        tableAttributes.put("schemaQualified", qualified);
        tableAttributes.put("databaseNamespace", namespace);
        LinkingNode table = node(
                serviceId,
                "table",
                "DATABASE_TABLE",
                tableAttributes,
                queryEvidence);
        var write = relation(
                serviceId,
                "write",
                id("query-symbol:" + serviceId),
                table.id(),
                "WRITES_TABLE",
                Map.of(),
                queryEvidence);
        return context(
                serviceId,
                List.of(service(serviceId, "Arbitrary", "arbitrary")),
                List.of(configuration, table),
                List.of(write));
    }
}
