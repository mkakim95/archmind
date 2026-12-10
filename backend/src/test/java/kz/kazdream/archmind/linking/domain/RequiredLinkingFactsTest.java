package kz.kazdream.archmind.linking.domain;

import static kz.kazdream.archmind.linking.domain.LinkingFactBand.OWN;
import static kz.kazdream.archmind.linking.domain.LinkingFactBand.PEERS;
import static kz.kazdream.archmind.linking.domain.LinkingFactDetail.FULL;
import static kz.kazdream.archmind.linking.domain.LinkingFactDetail.IDENTITY;
import static kz.kazdream.archmind.linking.domain.LinkingFactDetail.NONE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class RequiredLinkingFactsTest {

    @Test
    void declaresEachTypeAtExactlyTheBandAndDetailItWasRequestedAt() {
        RequiredLinkingFacts required = RequiredLinkingFacts.builder()
                .nodes(LinkingFactRequirement.of(FULL, IDENTITY), "RESOURCE_ENDPOINT")
                .nodes(LinkingFactRequirement.ownOnly(FULL), "CODE_SYMBOL")
                .relations(LinkingFactRequirement.ownOnly(FULL), "READS_RESOURCE")
                .build();

        assertThat(required.nodeTypes(OWN, FULL))
                .containsExactly("CODE_SYMBOL", "RESOURCE_ENDPOINT");
        assertThat(required.nodeTypes(PEERS, IDENTITY)).containsExactly("RESOURCE_ENDPOINT");
        assertThat(required.nodeTypes(PEERS, FULL)).isEmpty();
        assertThat(required.nodeTypes(PEERS)).containsExactly("RESOURCE_ENDPOINT");
        assertThat(required.relationTypes(OWN, FULL)).containsExactly("READS_RESOURCE");
        assertThat(required.relationTypes(PEERS)).isEmpty();
        assertThat(required.declaredNodeTypes())
                .containsExactly("CODE_SYMBOL", "RESOURCE_ENDPOINT");
    }

    @Test
    void widensATypeToTheWidestDetailAnyResolverAskedForInEachBand() {
        RequiredLinkingFacts narrow = RequiredLinkingFacts.builder()
                .nodes(LinkingFactRequirement.ownOnly(FULL), "CODE_SYMBOL", "RESOURCE_ENDPOINT")
                .relations(LinkingFactRequirement.ownOnly(IDENTITY), "EXPOSES_RESOURCE")
                .build();
        RequiredLinkingFacts wide = RequiredLinkingFacts.builder()
                .nodes(LinkingFactRequirement.of(IDENTITY, IDENTITY), "RESOURCE_ENDPOINT")
                .relations(LinkingFactRequirement.of(FULL, IDENTITY), "EXPOSES_RESOURCE")
                .build();

        RequiredLinkingFacts merged = narrow.merge(wide);

        assertThat(merged).isEqualTo(wide.merge(narrow));
        assertThat(merged.nodeRequirement("RESOURCE_ENDPOINT"))
                .isEqualTo(LinkingFactRequirement.of(FULL, IDENTITY));
        assertThat(merged.nodeRequirement("CODE_SYMBOL"))
                .isEqualTo(LinkingFactRequirement.ownOnly(FULL));
        assertThat(merged.relationRequirement("EXPOSES_RESOURCE"))
                .isEqualTo(LinkingFactRequirement.of(FULL, IDENTITY));
    }

    @Test
    void mergesToTheSameDeclarationRegardlessOfResolverOrder() {
        RequiredLinkingFacts left = RequiredLinkingFacts.builder()
                .nodes(LinkingFactRequirement.ownOnly(FULL), "EVENT_CHANNEL")
                .build();
        RequiredLinkingFacts right = RequiredLinkingFacts.builder()
                .nodes(LinkingFactRequirement.ownOnly(FULL), "DATA_RESOURCE")
                .build();

        assertThat(left.merge(right)).isEqualTo(right.merge(left));
        assertThat(left.merge(right).nodeTypes(OWN, FULL))
                .containsExactly("DATA_RESOURCE", "EVENT_CHANNEL");
    }

    @Test
    void reportsWhetherADeclarationReachesPastTheServiceBeingReconciled() {
        RequiredLinkingFacts ownOnly = RequiredLinkingFacts.builder()
                .nodes(LinkingFactRequirement.ownOnly(FULL), "DATA_RESOURCE")
                .relations(LinkingFactRequirement.ownOnly(FULL), "READS_RESOURCE")
                .build();
        RequiredLinkingFacts crossService = RequiredLinkingFacts.builder()
                .nodes(LinkingFactRequirement.of(FULL, IDENTITY), "RESOURCE_ENDPOINT")
                .build();

        assertThat(RequiredLinkingFacts.none().readsPeers()).isFalse();
        assertThat(ownOnly.readsPeers()).isFalse();
        assertThat(crossService.readsPeers()).isTrue();
    }

    @Test
    void treatsAnEmptyDeclarationAsTheNeutralElement() {
        RequiredLinkingFacts required = RequiredLinkingFacts.builder()
                .relations(LinkingFactRequirement.ownOnly(FULL), "READS_RESOURCE")
                .build();

        assertThat(RequiredLinkingFacts.none().isEmpty()).isTrue();
        assertThat(RequiredLinkingFacts.none().merge(required)).isEqualTo(required);
        assertThat(required.merge(RequiredLinkingFacts.none())).isEqualTo(required);
    }

    @Test
    void forgetsATypeThatIsDeclaredWithoutReadingAnything() {
        RequiredLinkingFacts required = RequiredLinkingFacts.builder()
                .nodes(LinkingFactRequirement.of(NONE, NONE), "RESOURCE_ENDPOINT")
                .build();

        assertThat(required.isEmpty()).isTrue();
        assertThat(required.declaredNodeTypes()).isEmpty();
        assertThat(required.nodeRequirement("RESOURCE_ENDPOINT"))
                .isEqualTo(LinkingFactRequirement.none());
    }

    @Test
    void rejectsBlankTypesAndMissingRequirements() {
        assertThatThrownBy(() -> RequiredLinkingFacts.builder()
                        .nodes(LinkingFactRequirement.ownOnly(FULL), "  "))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RequiredLinkingFacts.builder().relations(null, "READS_RESOURCE"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> LinkingFactRequirement.of(FULL, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RequiredLinkingFacts.none().merge(null))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
