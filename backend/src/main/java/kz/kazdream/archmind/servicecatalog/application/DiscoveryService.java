package kz.kazdream.archmind.servicecatalog.application;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import kz.kazdream.archmind.auth.application.DiscoveryAccess;
import kz.kazdream.archmind.servicecatalog.infrastructure.persistence.JdbcDiscoveryStore;
import kz.kazdream.archmind.source.application.RepositoryDiscoveryClients;
import kz.kazdream.archmind.source.application.port.out.SourceClientException;
import kz.kazdream.archmind.source.application.port.out.SourceFailureType;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@Service
public class DiscoveryService {
    public record Subscription(UUID id, String provider, String namespace, UUID targetGroupId, int inheritedAccess,
            int intervalHours, boolean enabled, Instant nextDueAt, UUID latestScanId, String latestState,
            UUID lastCompleteScanId, String failureCode) {}
    public record Item(@JsonFormat(shape = JsonFormat.Shape.STRING) long projectId,
            String fullName, String repositoryUrl, String defaultBranch,
            boolean archived, boolean empty, boolean fork, String decision, List<String> reasons) {}
    public record Preview(UUID id, UUID subscriptionId, String state, String failureCode, boolean importable,
            long total, Instant createdAt, Instant finishedAt, List<Item> items) {}

    private final JdbcDiscoveryStore store;
    private final RepositoryDiscoveryClients clients;
    private final DiscoveryAccess access;
    private final TransactionTemplate tx;

    public DiscoveryService(JdbcDiscoveryStore store, RepositoryDiscoveryClients clients, DiscoveryAccess access,
            PlatformTransactionManager transactions) {
        this.store = store;
        this.clients = clients;
        this.access = access;
        this.tx = new TransactionTemplate(transactions);
    }

    public UUID subscribe(SourceProvider provider, String namespace, UUID group, int hours, boolean enabled) {
        var actor = access.requireAdmin("DISCOVERY_SUBSCRIBE", group);
        if (provider == null || hours < 1 || hours > 8760) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        try {
            String normalized = clients.forProvider(provider).normalizeNamespace(namespace);
            if (normalized.length() > 255) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
            return store.create(provider, normalized, group, hours, enabled, actor);
        } catch (IllegalArgumentException | SourceClientException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid discovery source");
        } catch (DataIntegrityViolationException conflict) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Duplicate subscription or unavailable group");
        }
    }

    public void enable(UUID subscription, Boolean enabled) {
        var actor = access.requireAdmin("DISCOVERY_ENABLE", subscription);
        if (enabled == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        tx.executeWithoutResult(status -> store.enable(subscription, enabled, actor));
    }

    public List<Subscription> subscriptions() {
        access.requireAdmin("DISCOVERY_LIST", null);
        return tx.execute(status -> store.subscriptions(access::inheritedAccess));
    }

    public Preview preview(UUID id, int offset, int limit) {
        access.requireAdmin("DISCOVERY_PREVIEW", id);
        if (offset < 0 || limit < 1 || limit > 200) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        return tx.execute(status -> store.preview(id, offset, limit));
    }

    public UUID scan(UUID subscriptionId) {
        UUID actor = access.requireAdmin("DISCOVERY_SCAN", subscriptionId);
        return tx.execute(status -> store.enqueue(subscriptionId, actor));
    }

    public void scheduleDue() {
        tx.executeWithoutResult(status -> store.scheduleDue());
    }

    public boolean runOnePage() {
        var claim = store.claim();
        if (claim == null) return false;
        if (!access.isAdmin(claim.actor())) {
            store.fail(claim, "ACCESS_DENIED", null);
            return true;
        }
        try {
            var page = clients.forProvider(claim.provider()).list(claim.namespace(), claim.cursor(), 50);
            tx.executeWithoutResult(status -> {
                if (access.isAdmin(claim.actor())) store.commitPage(claim, page);
                else store.fail(claim, "ACCESS_DENIED", null);
            });
        } catch (SourceClientException failure) {
            Long delay = null;
            boolean deferred = failure.failureType() == SourceFailureType.ADMISSION_DELAY;
            if (failure.retryable() && (deferred || claim.failures() < 5)) {
                delay = 30L << claim.failures();
                if (failure.retryAfter() != null) {
                    var after = failure.retryAfter();
                    delay = Math.max(delay, after.toSeconds() + (after.getNano() == 0 ? 0 : 1));
                }
            }
            if (deferred) store.defer(claim, failure.failureType().name(), delay);
            else store.fail(claim, failure.failureType().name(), delay);
        } catch (DuplicateKeyException duplicate) {
            store.fail(claim, "MALFORMED_RESPONSE", null);
        } catch (RuntimeException failure) {
            store.fail(claim, "SCAN_FAILED", null);
        }
        return true;
    }
}
