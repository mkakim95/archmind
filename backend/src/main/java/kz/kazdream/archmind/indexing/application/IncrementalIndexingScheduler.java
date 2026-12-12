package kz.kazdream.archmind.indexing.application;

import java.time.Instant;
import java.util.Objects;
import kz.kazdream.archmind.servicecatalog.application.port.out.BranchIndexingPort;
import kz.kazdream.archmind.indexing.application.port.out.LegacyIndexRecoveryStore;
import kz.kazdream.archmind.indexing.domain.IndexingJobRequest;
import kz.kazdream.archmind.indexing.domain.IndexingJobType;
import kz.kazdream.archmind.indexing.domain.IndexingTrigger;
import kz.kazdream.archmind.servicecatalog.application.CatalogServiceReference;
import kz.kazdream.archmind.servicecatalog.application.port.out.ManualFullReindexPort;
import kz.kazdream.archmind.source.application.SourceRepositoryClients;
import kz.kazdream.archmind.source.application.port.out.SourceChangeEventSink;
import kz.kazdream.archmind.source.application.port.out.SourceClientException;
import kz.kazdream.archmind.source.application.port.out.SourceFailureType;
import kz.kazdream.archmind.source.application.port.out.SourceRepositoryClient;
import kz.kazdream.archmind.source.domain.RepositoryCoordinates;
import kz.kazdream.archmind.source.domain.SourceChangeEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class IncrementalIndexingScheduler implements SourceChangeEventSink, ManualFullReindexPort, BranchIndexingPort {

    private static final Logger LOGGER = LoggerFactory.getLogger(IncrementalIndexingScheduler.class);

    private final IndexingJobLifecycle lifecycle;
    private final SourceRepositoryClients clients;
    private final LegacyIndexRecoveryStore recovery;

    public IncrementalIndexingScheduler(
            IndexingJobLifecycle lifecycle, SourceRepositoryClients clients, LegacyIndexRecoveryStore recovery) {
        this.lifecycle = lifecycle;
        this.clients = clients;
        this.recovery = recovery;
    }

    @Override
    public void accept(SourceChangeEvent event) {
        SourceRepositoryClient client = clients.forRepository(event.repository());
        for (int attempt = 0; attempt < 3; attempt++) {
            var observed = lifecycle.observeBranch(event.serviceId(), event.afterSha());
            // A delivery can be late or refer to a branch rewritten since it was sent.
            // No transaction spans this provider read.
            var branch = client.getBranch(event.repository(), event.branch());
            if (!branch.name().equals(event.branch())) {
                throw new SourceClientException(SourceFailureType.MALFORMED_RESPONSE, "Unexpected source branch");
            }
            String target = branch.headCommitSha();
            if (target.equals(observed.tip())) {
                return;
            }
            boolean incremental = !event.forced() && event.beforeSha() != null && event.beforeSha().equals(observed.tip())
                    && event.afterSha().equals(target) && !observed.knownTarget();
            var request = new IndexingJobRequest(event.serviceId(), event.provider(), event.projectId(),
                    event.branch(), incremental ? event.beforeSha() : observed.head(), target,
                    incremental ? IndexingJobType.INCREMENTAL : IndexingJobType.FULL,
                    IndexingTrigger.WEBHOOK, null, null);
            var accepted = lifecycle.acceptWebhook(request, observed);
            if (accepted.isPresent()) {
                LOGGER.info("Indexing webhook service={} job={} branch={} commit={} scheduled={}",
                        event.serviceId(), accepted.get().job().id(), event.branch(), target, accepted.get().scheduled());
                return;
            }
        }
        throw new SourceClientException(SourceFailureType.TRANSIENT_FAILURE, "Branch moved during webhook admission");
    }

    @Override
    public Observation reconcile(CatalogServiceReference service) {
        var repository = coordinates(service);
        var client = clients.forRepository(repository);
        var sample = client.getBranch(repository, service.indexedBranch());
        if (!sample.name().equals(service.indexedBranch())) throw unexpectedBranch();
        var first = new Observation(service.repositoryId(), service.indexedBranchId(), sample.headCommitSha(), Instant.now());
        var observed = lifecycle.observeBranch(service.serviceId(), sample.headCommitSha());
        if (!observed.branchId().equals(service.indexedBranchId())) {
            throw new SourceClientException(SourceFailureType.TRANSIENT_FAILURE, "Branch binding changed");
        }
        if (sample.headCommitSha().equals(observed.tip())) return first;

        // Sample again after observing publication. The existing guarded admission
        // rechecks both the published generation and the reachable queue under lock.
        var head = client.getBranch(repository, service.indexedBranch());
        if (!head.name().equals(service.indexedBranch())) throw unexpectedBranch();
        var last = new Observation(service.repositoryId(), service.indexedBranchId(), head.headCommitSha(), Instant.now());
        if (head.headCommitSha().equals(observed.tip())) return last;
        var request = new IndexingJobRequest(service.serviceId(), service.provider(), service.providerProjectId(),
                head.name(), observed.head(), head.headCommitSha(), IndexingJobType.FULL,
                IndexingTrigger.WEBHOOK, null, null);
        lifecycle.acceptWebhook(request, observed);
        return last;
    }

    @Override
    public InitialIndex prepareInitial(CatalogServiceReference service) {
        var repository = coordinates(service);
        var observed = lifecycle.observeBranch(service.serviceId(), service.lastIndexedCommit());
        var request = pin(service, repository, observed.head());
        return new InitialIndex(request.targetCommitSha(), () -> lifecycle.acceptWebhook(request, observed)
                .orElseThrow(() -> new SourceClientException(SourceFailureType.TRANSIENT_FAILURE,
                        "Branch changed during admission")).job().id());
    }

    private IndexingJobRequest pin(CatalogServiceReference service, RepositoryCoordinates repository,
            String predecessor) {
        var client = clients.forRepository(repository);
        var branch = client.getBranch(repository, service.indexedBranch());
        var commit = client.getCommit(repository, branch.headCommitSha());
        if (!branch.name().equals(service.indexedBranch()) || !branch.headCommitSha().equals(commit.sha())) {
            throw unexpectedBranch();
        }
        return new IndexingJobRequest(service.serviceId(), service.provider(), service.providerProjectId(),
                branch.name(), predecessor, commit.sha(), IndexingJobType.FULL, IndexingTrigger.MANUAL,
                commit.authoredAt(), commit.committedAt());
    }

    private static SourceClientException unexpectedBranch() {
        return new SourceClientException(SourceFailureType.MALFORMED_RESPONSE, "Unexpected pinned source revision");
    }

    private static RepositoryCoordinates coordinates(CatalogServiceReference service) {
        if (!service.active()) throw new IllegalStateException("inactive services cannot be reindexed");
        return new RepositoryCoordinates(service.provider(), service.providerProjectId(), service.repositoryUrl());
    }

    @Override
    public ReindexReceipt request(CatalogServiceReference service) {
        Objects.requireNonNull(service, "service");
        var repository = coordinates(service);
        // Quarantine clears the published SHA. Observe the retained predecessor before the
        // remote calls so an operator can safely restart a cancelled or failed recovery.
        String predecessor = service.lastIndexedCommit() != null ? service.lastIndexedCommit()
                : recovery.unpublishedPredecessor(service.serviceId()).orElse(null);
        var request = pin(service, repository, predecessor);
        var acceptance = lifecycle.accept(request);
        LOGGER.info(
                "Manual full reindex accepted service={} job={} provider={} branch={} commit={} scheduled={}",
                service.serviceId(),
                acceptance.job().id(),
                service.provider(),
                request.branch(),
                request.targetCommitSha(),
                acceptance.scheduled());
        return new ReindexReceipt(acceptance.job().id(), acceptance.scheduled());
    }
}
