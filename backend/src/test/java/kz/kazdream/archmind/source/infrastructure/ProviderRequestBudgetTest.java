package kz.kazdream.archmind.source.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import kz.kazdream.archmind.servicecatalog.infrastructure.scheduling.DiscoveryImportScheduler;
import kz.kazdream.archmind.servicecatalog.infrastructure.scheduling.DiscoveryScheduler;
import kz.kazdream.archmind.source.application.port.out.SourceClientException;
import kz.kazdream.archmind.source.application.port.out.SourceFailureType;
import kz.kazdream.archmind.source.application.port.out.SourceRepositoryClient;
import kz.kazdream.archmind.source.infrastructure.gitea.GiteaClientConfiguration;
import kz.kazdream.archmind.source.infrastructure.gitea.GiteaProperties;
import kz.kazdream.archmind.source.infrastructure.github.GitHubClientConfiguration;
import kz.kazdream.archmind.source.infrastructure.github.GitHubProperties;
import kz.kazdream.archmind.source.infrastructure.gitlab.GitLabClientConfiguration;
import kz.kazdream.archmind.source.infrastructure.gitlab.GitLabProperties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class ProviderRequestBudgetTest {
    private final URI origin = URI.create("https://git.example/api");
    private final Clock clock = mock(Clock.class);
    private final Supplier<String> forbidden = () -> { throw new AssertionError("unexpected provider call"); };

    @Test
    void clientsStartWithOneBudgetAndDiscoveryDisabled() {
        var timeout = Duration.ofSeconds(1);
        new ApplicationContextRunner()
                .withInitializer(context -> context.getBeanFactory().setConversionService(
                        ApplicationConversionService.getSharedInstance()))
                .withPropertyValues("archmind.discovery.enabled=false", "archmind.provider-budget.max-wait=2s")
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(GiteaProperties.class, () -> new GiteaProperties(origin, "", "", timeout, timeout))
                .withBean(GitHubProperties.class, () -> new GitHubProperties(origin, "", "", timeout, timeout))
                .withBean(GitLabProperties.class, () -> new GitLabProperties(origin, "", "", timeout, timeout))
                .withUserConfiguration(ProviderRequestBudget.class, GiteaClientConfiguration.class,
                        GitHubClientConfiguration.class, GitLabClientConfiguration.class,
                        DiscoveryScheduler.class, DiscoveryImportScheduler.class)
                .run(context -> {
                    assertThat(context).hasSingleBean(ProviderRequestBudget.class)
                            .doesNotHaveBean(DiscoveryScheduler.class).doesNotHaveBean(DiscoveryImportScheduler.class);
                    assertThat(context.getBeansOfType(SourceRepositoryClient.class)).hasSize(3);
                });
    }

    @Test
    void activeTransactionUsesAvailableCapacityButNeverQueuesForSlotsOrRate() {
        when(clock.instant()).thenReturn(Instant.EPOCH);
        var budget = new ProviderRequestBudget(clock, 1, 1, Duration.ofSeconds(5));
        assertTimeoutPreemptively(Duration.ofSeconds(1), () -> {
            TransactionSynchronizationManager.setActualTransactionActive(true);
            try {
                assertThat(budget.execute(origin, () -> {
                    assertDeferred(budget); // The only slot is occupied.
                    return "ok";
                })).isEqualTo("ok");
                assertDeferred(budget); // Slot released, rate window still full.
            } finally {
                TransactionSynchronizationManager.setActualTransactionActive(false);
            }
        });
    }

    private void assertDeferred(ProviderRequestBudget budget) {
        assertThatThrownBy(() -> budget.execute(origin, forbidden))
                .isInstanceOfSatisfying(SourceClientException.class, failure -> {
                    assertThat(failure.failureType()).isEqualTo(SourceFailureType.ADMISSION_DELAY);
                    assertThat(failure.retryAfter()).isEqualTo(Duration.ofSeconds(1));
                });
    }

    @Test
    void localRateWindowCanRollOverDuringOneJob() {
        var budget = new ProviderRequestBudget(Clock.systemUTC(), 1, 1, Duration.ofSeconds(3));
        budget.execute(origin, () -> 1);
        assertThat(budget.execute(origin, () -> 2)).isEqualTo(2);
    }

    @Test
    void sharesSlotsAcrossFileReadsScansAndConfigurationFetches() throws Exception {
        when(clock.instant()).thenReturn(Instant.EPOCH);
        var budget = new ProviderRequestBudget(clock, 4, 20, Duration.ofSeconds(3));
        var entered = new CountDownLatch(4);
        var release = new CountDownLatch(1);
        var active = new AtomicInteger();
        var peak = new AtomicInteger();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var futures = new ArrayList<Future<Integer>>();
            try {
                for (String path : new String[]{"file", "scan", "config", "file", "scan", "config"}) {
                    futures.add(executor.submit(() -> budget.execute(origin.resolve(path), () -> {
                        peak.accumulateAndGet(active.incrementAndGet(), Math::max);
                        entered.countDown();
                        try {
                            return release.await(5, TimeUnit.SECONDS) ? 1 : 0;
                        } catch (InterruptedException e) {
                            throw new AssertionError(e);
                        } finally {
                            active.decrementAndGet();
                        }
                    })));
                }
                assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue();
                assertThat(budget.execute(URI.create("https://other.example"), () -> "ok")).isEqualTo("ok");
            } finally {
                release.countDown();
            }
            for (var result : futures) assertThat(result.get()).isOne();
        }
        assertThat(peak.get()).isEqualTo(4);
    }

    @Test
    void providerCooldownBlocksSameOriginWithoutCallingSupplier() {
        when(clock.instant()).thenReturn(Instant.EPOCH);
        var budget = new ProviderRequestBudget(clock, 1, 10, Duration.ofSeconds(3));
        var limited = new SourceClientException(SourceFailureType.RATE_LIMITED, "slow down", Duration.ofMinutes(2), null);
        assertThatThrownBy(() -> budget.execute(origin, () -> { throw limited; })).isSameAs(limited);
        when(clock.instant()).thenReturn(Instant.EPOCH.plusSeconds(30));
        assertThatThrownBy(() -> budget.execute(URI.create("https://GIT.example:443/scan"), forbidden))
                .isInstanceOfSatisfying(SourceClientException.class, e -> {
                    assertThat(e.failureType()).isEqualTo(SourceFailureType.ADMISSION_DELAY);
                    assertThat(e.retryAfter()).isEqualTo(Duration.ofSeconds(90));
                });
        assertThat(budget.execute(URI.create("https://git.example:9443"), () -> 2)).isEqualTo(2);
        when(clock.instant()).thenReturn(Instant.EPOCH.plusSeconds(120));
        assertThat(budget.execute(origin, () -> 1)).isOne();
    }

    @Test
    void rateIsIndependentOfConcurrencyAndExpiresWithClock() {
        when(clock.instant()).thenReturn(Instant.EPOCH);
        var budget = new ProviderRequestBudget(clock, 4, 1, Duration.ofMillis(10));
        budget.execute(origin, () -> 1);
        assertThatThrownBy(() -> budget.execute(origin, forbidden))
                .isInstanceOfSatisfying(SourceClientException.class, e -> assertThat(e.retryable()).isTrue());
        when(clock.instant()).thenReturn(Instant.EPOCH.plusSeconds(1));
        assertThat(budget.execute(origin, () -> 1)).isOne();
    }

    @Test
    void interruptedWaiterDoesNotRunOrLeakPermit() throws Exception {
        when(clock.instant()).thenReturn(Instant.EPOCH);
        var budget = new ProviderRequestBudget(clock, 1, 10, Duration.ofSeconds(3));
        var waiting = new CountDownLatch(1);
        var interrupted = new java.util.concurrent.FutureTask<>(() -> {
            waiting.countDown();
            assertThatThrownBy(() -> budget.execute(origin, forbidden)).isInstanceOf(SourceClientException.class);
            return Thread.currentThread().isInterrupted();
        });
        budget.execute(origin, () -> {
            var waiter = Thread.startVirtualThread(interrupted);
            try {
                assertThat(waiting.await(1, TimeUnit.SECONDS)).isTrue();
                waiter.interrupt();
                assertThat(interrupted.get(1, TimeUnit.SECONDS)).isTrue();
            } catch (Exception e) {
                throw new AssertionError(e);
            }
            return 1;
        });
        assertThat(budget.execute(origin, () -> 1)).isOne();
    }
}
