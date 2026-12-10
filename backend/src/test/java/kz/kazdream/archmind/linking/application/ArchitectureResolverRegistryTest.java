package kz.kazdream.archmind.linking.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import kz.kazdream.archmind.linking.application.port.out.ArchitectureLinkResolver;
import kz.kazdream.archmind.linking.application.port.out.LinkingFactHydrator;
import kz.kazdream.archmind.linking.domain.InteractionCandidate;
import kz.kazdream.archmind.linking.domain.LinkingContext;
import kz.kazdream.archmind.linking.domain.LinkingFactDetail;
import kz.kazdream.archmind.linking.domain.LinkingFactRequirement;
import kz.kazdream.archmind.linking.domain.RequiredLinkingFacts;
import org.junit.jupiter.api.Test;

class ArchitectureResolverRegistryTest {

    @Test
    void requestsTheUnionOfEveryRegisteredResolverDeclaration() {
        ArchitectureResolverRegistry registry = new ArchitectureResolverRegistry(List.of(
                resolver("narrow", RequiredLinkingFacts.builder()
                        .nodes(
                                LinkingFactRequirement.ownOnly(LinkingFactDetail.FULL),
                                "CODE_SYMBOL",
                                "RESOURCE_ENDPOINT")
                        .relations(
                                LinkingFactRequirement.ownOnly(LinkingFactDetail.FULL),
                                "READS_RESOURCE")
                        .build()),
                resolver("wide", RequiredLinkingFacts.builder()
                        .nodes(
                                LinkingFactRequirement.of(
                                        LinkingFactDetail.IDENTITY, LinkingFactDetail.IDENTITY),
                                "RESOURCE_ENDPOINT")
                        .relations(
                                LinkingFactRequirement.of(
                                        LinkingFactDetail.FULL, LinkingFactDetail.IDENTITY),
                                "EXPOSES_RESOURCE")
                        .build())));

        RequiredLinkingFacts required = registry.requiredFacts();

        assertThat(required.nodeRequirement("RESOURCE_ENDPOINT"))
                .isEqualTo(LinkingFactRequirement.of(
                        LinkingFactDetail.FULL, LinkingFactDetail.IDENTITY));
        assertThat(required.nodeRequirement("CODE_SYMBOL"))
                .isEqualTo(LinkingFactRequirement.ownOnly(LinkingFactDetail.FULL));
        assertThat(required.relationRequirement("EXPOSES_RESOURCE"))
                .isEqualTo(LinkingFactRequirement.of(
                        LinkingFactDetail.FULL, LinkingFactDetail.IDENTITY));
        assertThat(required.relationRequirement("READS_RESOURCE"))
                .isEqualTo(LinkingFactRequirement.ownOnly(LinkingFactDetail.FULL));
        assertThat(required.readsPeers()).isTrue();
    }

    @Test
    void requestsNothingWithoutRegisteredResolvers() {
        assertThat(new ArchitectureResolverRegistry(List.of()).requiredFacts())
                .isEqualTo(RequiredLinkingFacts.none());
    }

    @Test
    void refusesAResolverThatDoesNotDeclareWhatItReads() {
        assertThatThrownBy(() ->
                        new ArchitectureResolverRegistry(List.of(resolver("undeclared", null))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("undeclared");
    }

    private static ArchitectureLinkResolver resolver(
            String name, RequiredLinkingFacts requiredFacts) {
        return new ArchitectureLinkResolver() {

            @Override
            public String name() {
                return name;
            }

            @Override
            public String version() {
                return "1.0.0";
            }

            @Override
            public RequiredLinkingFacts requiredFacts() {
                return requiredFacts;
            }

            @Override
            public List<InteractionCandidate> resolve(
                    LinkingContext context, LinkingFactHydrator hydrator) {
                return List.of();
            }
        };
    }
}
