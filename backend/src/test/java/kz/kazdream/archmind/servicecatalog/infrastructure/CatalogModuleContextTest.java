package kz.kazdream.archmind.servicecatalog.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import kz.kazdream.archmind.servicecatalog.application.port.in.CatalogIndexingStatusPort;
import kz.kazdream.archmind.servicecatalog.application.port.in.CatalogLookup;
import kz.kazdream.archmind.servicecatalog.application.port.in.ServiceCatalogUseCase;
import kz.kazdream.archmind.servicecatalog.application.port.in.ServiceGroupUseCase;
import kz.kazdream.archmind.servicecatalog.application.port.out.SourceRepositoryValidationPort;
import kz.kazdream.archmind.source.application.port.out.ActiveSourceRepositoryLookup;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "spring.flyway.enabled=false")
class CatalogModuleContextTest {

    @Autowired
    ServiceCatalogUseCase catalog;

    @Autowired
    ServiceGroupUseCase groups;

    @Autowired
    CatalogLookup lookup;

    @Autowired
    CatalogIndexingStatusPort indexingStatus;

    @Autowired
    SourceRepositoryValidationPort sourceValidation;

    /** Owned by the source module and satisfied here, so the dependency runs catalog to source. */
    @Autowired
    ActiveSourceRepositoryLookup activeRepositories;

    @Test
    void wiresThePackagedModuleBoundaries() {
        assertThat(catalog).isNotNull();
        assertThat(groups).isNotNull();
        assertThat(lookup).isNotNull();
        assertThat(indexingStatus).isNotNull();
        assertThat(sourceValidation).isNotNull();
        assertThat(activeRepositories).isNotNull();
    }
}
