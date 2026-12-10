package kz.kazdream.archmind.source.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import kz.kazdream.archmind.source.application.port.in.SourceChangeDataPort;
import kz.kazdream.archmind.source.application.port.in.SourceLinkPort;
import kz.kazdream.archmind.source.application.port.in.SourceSnapshotDataPort;
import kz.kazdream.archmind.source.application.port.in.PushWebhookUseCase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "spring.flyway.enabled=false")
class SourceModuleContextTest {

    @Autowired
    PushWebhookUseCase webhook;

    @Autowired
    SourceChangeDataPort changeData;

    @Autowired
    SourceLinkPort sourceLinks;

    @Autowired
    SourceSnapshotDataPort snapshots;

    @Test
    void wiresThePackagedModuleBoundaries() {
        assertThat(webhook).isNotNull();
        assertThat(changeData).isNotNull();
        assertThat(sourceLinks).isNotNull();
        assertThat(snapshots).isNotNull();
    }
}
