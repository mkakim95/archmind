package kz.kazdream.archmind.source.infrastructure;

import kz.kazdream.archmind.source.application.port.out.SourceChangeEventSink;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class SourceModuleConfiguration {

    private static final Logger LOGGER = LoggerFactory.getLogger(SourceModuleConfiguration.class);

    @Bean
    @ConditionalOnMissingBean(SourceChangeEventSink.class)
    SourceChangeEventSink pendingIndexingSink() {
        return event -> LOGGER.info(
                "Source change awaits indexing implementation provider={} project={} branch={} after={}",
                event.provider(),
                event.projectId(),
                event.branch(),
                event.afterSha());
    }
}
