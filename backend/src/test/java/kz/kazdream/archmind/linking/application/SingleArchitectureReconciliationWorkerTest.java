package kz.kazdream.archmind.linking.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.linking.LinkingProperties;
import kz.kazdream.archmind.linking.application.port.out.ArchitectureLinkResolver;
import kz.kazdream.archmind.linking.application.port.out.ArchitectureLinkingFactQueryPort;
import kz.kazdream.archmind.linking.application.port.out.ArchitectureProjectionStore;
import kz.kazdream.archmind.linking.application.port.out.ArchitectureReconciliationJobStore;
import kz.kazdream.archmind.linking.application.port.out.LinkingFactAccess;
import kz.kazdream.archmind.linking.application.port.out.LinkingFactHydrator;
import kz.kazdream.archmind.linking.domain.ArchitectureReconciliationJob;
import kz.kazdream.archmind.linking.domain.CanonicalResource;
import kz.kazdream.archmind.linking.domain.InteractionCandidate;
import kz.kazdream.archmind.linking.domain.InteractionDraft;
import kz.kazdream.archmind.linking.domain.InteractionStatus;
import kz.kazdream.archmind.linking.domain.LinkingContext;
import kz.kazdream.archmind.linking.domain.LinkingEvidence;
import kz.kazdream.archmind.linking.domain.LinkingFacts;
import kz.kazdream.archmind.linking.domain.ReconciliationJobStatus;
import kz.kazdream.archmind.linking.domain.RequiredLinkingFacts;
import kz.kazdream.archmind.linking.domain.ResolvedInteraction;
import kz.kazdream.archmind.linking.domain.ResourceKind;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class SingleArchitectureReconciliationWorkerTest {

    private static final Instant NOW = Instant.parse("2026-08-05T10:00:00Z");

    @Test
    void publishesAnEmptyReadyProjectionForARepositoryWithoutSupportedCapabilities() {
        ArchitectureReconciliationJobStore jobs = mock(ArchitectureReconciliationJobStore.class);
        ArchitectureLinkingFactQueryPort facts = mock(ArchitectureLinkingFactQueryPort.class);
        ArchitectureProjectionStore projections = mock(ArchitectureProjectionStore.class);
        ArchitectureReconciliationJob job = job();
        LinkingContext emptyFacts = context(job);
        when(jobs.claimNext(NOW, NOW.minus(Duration.ofMinutes(2))))
                .thenReturn(Optional.of(job));
        when(facts.open(job.serviceId(), job.indexedCommitId(), RequiredLinkingFacts.none()))
                .thenReturn(access(emptyFacts));
        when(projections.replace(
                        eq(job.serviceId()),
                        eq(job.indexedCommitId()),
                        eq(job.generation()),
                        anyInt(),
                        anyString(),
                        anyList()))
                .thenReturn(true);
        when(jobs.markCompleted(job.id(), job.attemptCount(), NOW)).thenReturn(true);
        SingleArchitectureReconciliationWorker worker = worker(jobs, facts, projections);

        assertThat(worker.runOne()).isTrue();

        verify(projections).replace(
                eq(job.serviceId()),
                eq(job.indexedCommitId()),
                eq(job.generation()),
                anyInt(),
                anyString(),
                eq(List.of()));
        verify(jobs).markCompleted(job.id(), job.attemptCount(), NOW);
    }

    @Test
    void marksAComputedGenerationSupersededWhenTheFrontierMovedBeforePublish() {
        ArchitectureReconciliationJobStore jobs = mock(ArchitectureReconciliationJobStore.class);
        ArchitectureLinkingFactQueryPort facts = mock(ArchitectureLinkingFactQueryPort.class);
        ArchitectureProjectionStore projections = mock(ArchitectureProjectionStore.class);
        ArchitectureReconciliationJob job = job();
        when(jobs.claimNext(any(), any())).thenReturn(Optional.of(job));
        when(facts.open(job.serviceId(), job.indexedCommitId(), RequiredLinkingFacts.none()))
                .thenReturn(access(context(job)));
        when(projections.replace(any(), any(), anyLong(), anyInt(), anyString(), anyList()))
                .thenReturn(false);
        when(jobs.markSuperseded(
                        job.id(),
                        job.attemptCount(),
                        "Projection frontier advanced while resolver was running",
                        NOW))
                .thenReturn(true);

        assertThat(worker(jobs, facts, projections).runOne()).isTrue();

        verify(jobs).markSuperseded(
                eq(job.id()),
                eq(job.attemptCount()),
                eq("Projection frontier advanced while resolver was running"),
                eq(NOW));
    }

    @Test
    void treatsCompletionByAStaleAttemptAsExpectedLeaseLoss() {
        ArchitectureReconciliationJobStore jobs = mock(ArchitectureReconciliationJobStore.class);
        ArchitectureLinkingFactQueryPort facts = mock(ArchitectureLinkingFactQueryPort.class);
        ArchitectureProjectionStore projections = mock(ArchitectureProjectionStore.class);
        ArchitectureReconciliationJob job = job();
        when(jobs.claimNext(any(), any())).thenReturn(Optional.of(job));
        when(facts.open(job.serviceId(), job.indexedCommitId(), RequiredLinkingFacts.none()))
                .thenReturn(access(context(job)));
        when(projections.replace(any(), any(), anyLong(), anyInt(), anyString(), anyList()))
                .thenReturn(true);
        when(jobs.markCompleted(job.id(), job.attemptCount(), NOW)).thenReturn(false);

        assertThat(worker(jobs, facts, projections).runOne()).isTrue();

        verify(jobs).markCompleted(job.id(), job.attemptCount(), NOW);
        verify(jobs, never()).markRetryable(any(), anyInt(), anyString(), any(), any());
    }

    @Test
    void treatsRetryTransitionByAStaleAttemptAsExpectedLeaseLoss() {
        ArchitectureReconciliationJobStore jobs = mock(ArchitectureReconciliationJobStore.class);
        ArchitectureLinkingFactQueryPort facts = mock(ArchitectureLinkingFactQueryPort.class);
        ArchitectureProjectionStore projections = mock(ArchitectureProjectionStore.class);
        ArchitectureReconciliationJob job = job();
        when(jobs.claimNext(any(), any())).thenReturn(Optional.of(job));
        when(facts.open(job.serviceId(), job.indexedCommitId(), RequiredLinkingFacts.none()))
                .thenThrow(new IllegalStateException("broken facts"));

        assertThat(worker(jobs, facts, projections).runOne()).isTrue();

        verify(jobs).markRetryable(
                job.id(),
                job.attemptCount(),
                "IllegalStateException: broken facts",
                NOW.plusSeconds(30),
                NOW);
    }

    @Test
    void discardsOneInvalidInteractionAndPublishesTheRemainingProjection(CapturedOutput output) {
        ArchitectureReconciliationJobStore jobs = mock(ArchitectureReconciliationJobStore.class);
        ArchitectureLinkingFactQueryPort facts = mock(ArchitectureLinkingFactQueryPort.class);
        ArchitectureProjectionStore projections = mock(ArchitectureProjectionStore.class);
        ArchitectureReconciliationJob job = job();
        LinkingContext context = context(job);
        InteractionDraft invalidDraft = new InteractionDraft(
                resource("invalid"), "INTERACTS_WITH", "", InteractionStatus.CONFIRMED);
        InteractionDraft validDraft = new InteractionDraft(
                resource("valid"), "INTERACTS_WITH", "", InteractionStatus.CONFIRMED);
        validDraft.addEvidence(List.of(evidence(job.serviceId())), "INTERACTION");
        InteractionCandidate invalid = new InteractionCandidate(
                invalidDraft, 1.0, Set.of("INTERACTION"), Map.of());
        InteractionCandidate valid = new InteractionCandidate(
                validDraft, 1.0, Set.of("INTERACTION"), Map.of());
        ArchitectureLinkResolver resolver = resolver(List.of(invalid, valid));
        ResolvedInteraction expected = valid.toResolvedInteraction(
                job.serviceId(), resolver.name(), resolver.version());
        when(jobs.claimNext(NOW, NOW.minus(Duration.ofMinutes(2))))
                .thenReturn(Optional.of(job));
        when(facts.open(job.serviceId(), job.indexedCommitId(), RequiredLinkingFacts.none()))
                .thenReturn(access(context));
        when(projections.replace(
                        eq(job.serviceId()),
                        eq(job.indexedCommitId()),
                        eq(job.generation()),
                        anyInt(),
                        anyString(),
                        anyList()))
                .thenReturn(true);
        when(jobs.markCompleted(job.id(), job.attemptCount(), NOW)).thenReturn(true);

        assertThat(worker(jobs, facts, projections, resolver).runOne()).isTrue();

        verify(projections).replace(
                eq(job.serviceId()),
                eq(job.indexedCommitId()),
                eq(job.generation()),
                anyInt(),
                anyString(),
                eq(List.of(expected)));
        verify(jobs).markCompleted(job.id(), job.attemptCount(), NOW);
        verify(jobs, never()).markRetryable(any(), anyInt(), anyString(), any(), any());
        assertThat(output)
                .contains("discarded invalid interaction")
                .contains("required evidence role has no evidence support: INTERACTION");
    }

    private static SingleArchitectureReconciliationWorker worker(
            ArchitectureReconciliationJobStore jobs,
            ArchitectureLinkingFactQueryPort facts,
            ArchitectureProjectionStore projections,
            ArchitectureLinkResolver... resolvers) {
        return new SingleArchitectureReconciliationWorker(
                jobs,
                facts,
                projections,
                new ArchitectureResolverRegistry(List.of(resolvers)),
                new LinkingProperties(
                        Duration.ZERO,
                        Duration.ofSeconds(1),
                        Duration.ofMinutes(2),
                        Duration.ofSeconds(2),
                        Duration.ofSeconds(30),
                        5,
                        100,
                        Duration.ZERO),
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static ArchitectureLinkResolver resolver(List<InteractionCandidate> candidates) {
        return new ArchitectureLinkResolver() {

            @Override
            public String name() {
                return "generic";
            }

            @Override
            public String version() {
                return "1.0.0";
            }

            @Override
            public RequiredLinkingFacts requiredFacts() {
                return RequiredLinkingFacts.none();
            }

            @Override
            public List<InteractionCandidate> resolve(
                    LinkingContext context, LinkingFactHydrator hydrator) {
                return candidates;
            }
        };
    }

    private static LinkingContext context(ArchitectureReconciliationJob job) {
        return new LinkingContext(
                job.serviceId(),
                job.indexedCommitId(),
                "a".repeat(40),
                List.of(),
                LinkingFacts.empty());
    }

    /** No resolver under test reaches past its own service, so nothing is hydrated. */
    private static LinkingFactAccess access(LinkingContext context) {
        return new LinkingFactAccess(context, new LinkingFactHydrator() {

            @Override
            public LinkingFacts peers(Set<UUID> serviceIds) {
                return LinkingFacts.empty();
            }

            @Override
            public LinkingFacts hydrate(Set<UUID> nodeIds, Set<UUID> relationIds) {
                return LinkingFacts.empty();
            }
        });
    }

    private static CanonicalResource resource(String key) {
        return CanonicalResource.create(
                new ResourceKind("GENERIC_RESOURCE"),
                "namespace",
                key,
                key,
                Map.of());
    }

    private static LinkingEvidence evidence(UUID serviceId) {
        return new LinkingEvidence(
                UUID.randomUUID(),
                serviceId,
                UUID.randomUUID(),
                "repository",
                "GENERIC",
                "https://source.example.test/repository.git",
                "src/resource.txt",
                1,
                2,
                "a".repeat(40),
                "generic-analyzer",
                "1.0.0",
                1.0);
    }

    private static ArchitectureReconciliationJob job() {
        return new ArchitectureReconciliationJob(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                4,
                ReconciliationJobStatus.RUNNING,
                1);
    }
}
