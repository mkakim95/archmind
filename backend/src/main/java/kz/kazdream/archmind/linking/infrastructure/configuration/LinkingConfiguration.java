package kz.kazdream.archmind.linking.infrastructure.configuration;

import java.time.Clock;
import java.util.List;
import kz.kazdream.archmind.linking.LinkingProperties;
import kz.kazdream.archmind.linking.application.ArchitectureResolverRegistry;
import kz.kazdream.archmind.linking.application.SingleArchitectureReconciliationWorker;
import kz.kazdream.archmind.linking.application.port.out.ArchitectureLinkResolver;
import kz.kazdream.archmind.linking.application.port.out.ArchitectureLinkingFactQueryPort;
import kz.kazdream.archmind.linking.application.port.out.ArchitectureProjectionStore;
import kz.kazdream.archmind.linking.application.port.out.ArchitectureReconciliationJobStore;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class LinkingConfiguration {

    @Bean
    ArchitectureResolverRegistry architectureResolverRegistry(
            List<ArchitectureLinkResolver> resolvers) {
        return new ArchitectureResolverRegistry(resolvers);
    }

    @Bean
    SingleArchitectureReconciliationWorker architectureReconciliationWorker(
            ArchitectureReconciliationJobStore jobs,
            ArchitectureLinkingFactQueryPort facts,
            ArchitectureProjectionStore projections,
            ArchitectureResolverRegistry registry,
            LinkingProperties properties) {
        return new SingleArchitectureReconciliationWorker(
                jobs, facts, projections, registry, properties, Clock.systemUTC());
    }
}
