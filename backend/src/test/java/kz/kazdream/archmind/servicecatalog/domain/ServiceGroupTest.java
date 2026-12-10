package kz.kazdream.archmind.servicecatalog.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class ServiceGroupTest {

    private static final Instant NOW = Instant.parse("2026-07-22T05:00:00Z");

    @Test
    void buildsASlugPathFromTheGroupNames() {
        ServiceGroup platform = ServiceGroup.create("  Knowledge   Base ", null, NOW);
        ServiceGroup migrations = ServiceGroup.create("Migration Services", platform, NOW);

        assertThat(platform.name()).isEqualTo("Knowledge Base");
        assertThat(platform.path()).isEqualTo("knowledge-base");
        assertThat(platform.depth()).isZero();
        assertThat(platform.parentId()).isNull();
        assertThat(migrations.path()).isEqualTo("knowledge-base/migration-services");
        assertThat(migrations.depth()).isEqualTo(1);
        assertThat(migrations.parentId()).isEqualTo(platform.id());
    }

    @Test
    void keepsLettersOfAnyScriptInTheSlug() {
        ServiceGroup group = ServiceGroup.create("Платформа Данных", null, NOW);

        assertThat(group.path()).isEqualTo("платформа-данных");
    }

    @Test
    void rejectsNamesWithoutLettersOrDigits() {
        assertThatThrownBy(() -> ServiceGroup.create("- / -", null, NOW))
                .isInstanceOf(CatalogValidationException.class)
                .hasMessageContaining("at least one letter or digit");
    }

    @Test
    void movesASubgroupToAnotherParent() {
        ServiceGroup platform = ServiceGroup.create("Platform", null, NOW);
        ServiceGroup payments = ServiceGroup.create("Payments", null, NOW);
        ServiceGroup billing = ServiceGroup.create("Billing", platform, NOW);

        ServiceGroup moved = billing.reconfigure("Billing", payments, NOW.plusSeconds(60));

        assertThat(moved.path()).isEqualTo("payments/billing");
        assertThat(moved.parentId()).isEqualTo(payments.id());
        assertThat(moved.createdAt()).isEqualTo(billing.createdAt());
        assertThat(moved.updatedAt()).isEqualTo(NOW.plusSeconds(60));
        assertThat(moved.moved(billing)).isTrue();
    }

    @Test
    void renamesAGroupWithoutMovingIt() {
        ServiceGroup platform = ServiceGroup.create("Platform", null, NOW);
        ServiceGroup billing = ServiceGroup.create("Billing", platform, NOW);

        ServiceGroup renamed = billing.reconfigure("Invoicing", platform, NOW.plusSeconds(60));

        assertThat(renamed.path()).isEqualTo("platform/invoicing");
        assertThat(renamed.moved(billing)).isTrue();
        assertThat(renamed.reconfigure("Invoicing", platform, NOW).moved(renamed)).isFalse();
    }

    @Test
    void rejectsMovingAGroupIntoItselfOrItsOwnSubgroup() {
        ServiceGroup platform = ServiceGroup.create("Platform", null, NOW);
        ServiceGroup billing = ServiceGroup.create("Billing", platform, NOW);

        assertThatThrownBy(() -> platform.reconfigure("Platform", platform, NOW))
                .isInstanceOf(CatalogValidationException.class)
                .hasMessageContaining("itself");
        assertThatThrownBy(() -> platform.reconfigure("Platform", billing, NOW))
                .isInstanceOf(CatalogValidationException.class)
                .hasMessageContaining("subgroups");
    }

    @Test
    void refusesToNestDeeperThanTheSupportedDepth() {
        ServiceGroup group = ServiceGroup.create("Level 0", null, NOW);
        for (int level = 1; level < ServiceGroup.MAX_DEPTH; level++) {
            group = ServiceGroup.create("Level " + level, group, NOW);
        }
        ServiceGroup deepest = group;

        assertThat(deepest.depth()).isEqualTo(ServiceGroup.MAX_DEPTH - 1);
        assertThatThrownBy(() -> ServiceGroup.create("Too deep", deepest, NOW))
                .isInstanceOf(CatalogValidationException.class)
                .hasMessageContaining("nest deeper");
    }

    @Test
    void reportsSubtreeHeightForMoveValidation() {
        ServiceGroup platform = ServiceGroup.create("Platform", null, NOW);
        ServiceGroup billing = ServiceGroup.create("Billing", platform, NOW);
        ServiceGroup invoices = ServiceGroup.create("Invoices", billing, NOW);

        assertThat(platform.subtreeHeight(invoices.depth())).isEqualTo(2);
        assertThat(invoices.isInside(platform)).isTrue();
        assertThat(platform.isInside(invoices)).isFalse();
    }
}
