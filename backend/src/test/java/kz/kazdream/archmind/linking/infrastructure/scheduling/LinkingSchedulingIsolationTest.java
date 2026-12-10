package kz.kazdream.archmind.linking.infrastructure.scheduling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import kz.kazdream.archmind.linking.LinkingProperties;
import kz.kazdream.archmind.linking.application.SingleArchitectureReconciliationWorker;
import kz.kazdream.archmind.linking.infrastructure.persistence.ArchitectureProjectionStartup;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.task.TaskSchedulingAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Component;

/**
 * Reconciliation drains a whole queue inside a single poll, so it must not run on
 * the scheduler shared with indexing and embedding polling.
 */
class LinkingSchedulingIsolationTest {

    private static final long AWAIT_SECONDS = 5;

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(TaskSchedulingAutoConfiguration.class))
            .withUserConfiguration(TestSchedulingConfiguration.class)
            .withPropertyValues(
                    "archmind.linking.poll-interval=50ms",
                    "archmind.linking.initial-delay=0s",
                    "spring.task.scheduling.pool.size=2");

    @Test
    void keepsSpringBootsSharedSchedulerAlongsideTheLinkingOne() {
        runner.withPropertyValues("archmind.linking.startup-scan-delay=1h").run(context -> {
            assertThat(context).hasBean("taskScheduler");
            assertThat(context.getBean("taskScheduler", ThreadPoolTaskScheduler.class).getPoolSize())
                    .as("the shared scheduler still honors spring.task.scheduling.pool.size")
                    .isEqualTo(2);
            assertThat(context.getBean(LinkingSchedulingConfiguration.SCHEDULER, TaskScheduler.class))
                    .isNotSameAs(context.getBean("taskScheduler", TaskScheduler.class));
        });
    }

    @Test
    void runsBothLinkingTasksOnTheDedicatedScheduler() {
        runner.withPropertyValues("archmind.linking.startup-scan-delay=0s").run(context -> {
            LinkingTasks tasks = context.getBean(LinkingTasks.class);

            assertThat(tasks.polled.await(AWAIT_SECONDS, TimeUnit.SECONDS)).isTrue();
            assertThat(tasks.scanned.await(AWAIT_SECONDS, TimeUnit.SECONDS)).isTrue();
            assertThat(tasks.pollThread.get()).startsWith("archmind-linking-");
            assertThat(tasks.scanThread.get()).startsWith("archmind-linking-");
        });
    }

    @Test
    void keepsTheSharedSchedulerFreeWhileDrainingJobs() {
        // The startup scan shares the linking scheduler, so it is parked out of the way:
        // this asserts the isolation of the poll, not the size of the linking pool.
        runner.withPropertyValues("archmind.linking.startup-scan-delay=1h", "test.block-poll=true")
                .run(context -> {
            LinkingTasks tasks = context.getBean(LinkingTasks.class);
            try {
                assertThat(tasks.polled.await(AWAIT_SECONDS, TimeUnit.SECONDS)).isTrue();
                assertThat(context.getBean(SharedSchedulerTask.class)
                                .ran
                                .await(AWAIT_SECONDS, TimeUnit.SECONDS))
                        .as("a task on the shared scheduler runs while linking drains its queue")
                        .isTrue();
            } finally {
                tasks.releasePoll();
            }
        });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @Import({
        LinkingSchedulingConfiguration.class,
        ScheduledArchitectureReconciliationWorker.class,
        ScheduledArchitectureProjectionStartup.class,
        SharedSchedulerTask.class
    })
    static class TestSchedulingConfiguration {

        @Bean
        LinkingTasks linkingTasks(@Value("${test.block-poll:false}") boolean blockPoll) {
            return new LinkingTasks(blockPoll);
        }

        @Bean
        LinkingProperties linkingProperties() {
            return new LinkingProperties(
                    Duration.ZERO,
                    Duration.ofSeconds(1),
                    Duration.ofMinutes(2),
                    Duration.ofSeconds(2),
                    Duration.ofSeconds(30),
                    5,
                    10,
                    Duration.ZERO);
        }

        @Bean
        ArchitectureProjectionReadiness architectureProjectionReadiness() {
            ArchitectureProjectionReadiness readiness = new ArchitectureProjectionReadiness();
            readiness.markStartupScanCompleted();
            return readiness;
        }

        @Bean
        SingleArchitectureReconciliationWorker reconciliationWorker(LinkingTasks tasks) {
            return tasks.worker;
        }

        @Bean
        ArchitectureProjectionStartup projectionStartup(LinkingTasks tasks) {
            return tasks.startup;
        }
    }

    /** Records which thread each linking task ran on, and can park the poll indefinitely. */
    static class LinkingTasks {

        private final CountDownLatch polled = new CountDownLatch(1);
        private final CountDownLatch scanned = new CountDownLatch(1);
        private final AtomicReference<String> pollThread = new AtomicReference<>();
        private final AtomicReference<String> scanThread = new AtomicReference<>();
        private final CountDownLatch release = new CountDownLatch(1);
        private final boolean blocking;

        private final SingleArchitectureReconciliationWorker worker =
                mock(SingleArchitectureReconciliationWorker.class);
        private final ArchitectureProjectionStartup startup =
                mock(ArchitectureProjectionStartup.class);

        LinkingTasks(boolean blocking) {
            this.blocking = blocking;
            when(worker.runOne()).thenAnswer(invocation -> {
                pollThread.compareAndSet(null, Thread.currentThread().getName());
                polled.countDown();
                if (blocking) {
                    release.await(AWAIT_SECONDS * 2, TimeUnit.SECONDS);
                }
                return false;
            });
            doAnswer(invocation -> {
                scanThread.compareAndSet(null, Thread.currentThread().getName());
                scanned.countDown();
                return null;
            })
                    .when(startup)
                    .run();
        }

        void releasePoll() {
            release.countDown();
        }
    }

    /** Stands in for indexing and embedding polling on the shared application scheduler. */
    @Component
    static class SharedSchedulerTask {

        private final CountDownLatch ran = new CountDownLatch(1);

        @Scheduled(fixedDelay = 50)
        void poll() {
            ran.countDown();
        }
    }
}
