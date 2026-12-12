package kz.kazdream.archmind.servicecatalog.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import kz.kazdream.archmind.auth.application.DiscoveryAccess;
import kz.kazdream.archmind.servicecatalog.application.port.out.BranchIndexingPort;
import kz.kazdream.archmind.servicecatalog.infrastructure.persistence.JdbcDiscoveryStore;
import kz.kazdream.archmind.servicecatalog.infrastructure.persistence.JdbcImportStore;
import kz.kazdream.archmind.servicecatalog.infrastructure.persistence.JdbcImportStore.Claim;
import kz.kazdream.archmind.source.application.RepositoryDiscoveryClients;
import kz.kazdream.archmind.source.application.port.out.SourceClientException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@Service
public class DiscoveryImportService {
    private final DiscoveryAccess access;
    private final JdbcDiscoveryStore scans;
    private final JdbcImportStore store;
    private final RepositoryDiscoveryClients clients;
    private final ServiceCatalogService catalog;
    private final BranchIndexingPort indexing;
    private final TransactionTemplate transactions;

    public DiscoveryImportService(DiscoveryAccess access, JdbcDiscoveryStore scans, JdbcImportStore store,
            RepositoryDiscoveryClients clients, ServiceCatalogService catalog, BranchIndexingPort indexing,
            TransactionTemplate transactions) {
        this.access = access;
        this.scans = scans;
        this.store = store;
        this.clients = clients;
        this.catalog = catalog;
        this.indexing = indexing;
        this.transactions = transactions;
    }

    public UUID submit(UUID scanId, Map<Long, String> selectedNames, String idempotencyKey) {
        UUID actor = access.requireAdmin("IMPORT", scanId);
        if (selectedNames == null || selectedNames.isEmpty() || selectedNames.size() > 1000
                || idempotencyKey == null || !idempotencyKey.matches("[a-zA-Z0-9_-]{1,128}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        var names = new TreeMap<Long, String>();
        selectedNames.forEach((project, name) -> {
            String approved = name == null ? "" : name.strip();
            if (project == null || project < 1 || approved.length() > 200
                    || approved.chars().anyMatch(Character::isISOControl)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
            }
            names.put(project, approved);
        });
        String hash = hash(scanId, names);
        return transactions.execute(tx -> {
            UUID id = UUID.randomUUID();
            UUID existing = store.reserve(id, actor, scanId, idempotencyKey, hash);
            if (!existing.equals(id)) return existing;
            scans.requireImportable(scanId);
            names.forEach((project, name) -> store.add(id, scanId, project, name));
            return id;
        });
    }

    private static String hash(UUID scanId, Map<Long, String> names) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            digest.update(scanId.toString().getBytes(StandardCharsets.UTF_8));
            names.forEach((project, name) -> digest.update(("\n" + project + ":" + name).getBytes(StandardCharsets.UTF_8)));
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public JdbcImportStore.Receipt get(UUID id) {
        access.requireAdmin("VIEW_IMPORT", id);
        return store.get(id);
    }

    public List<JdbcImportStore.Summary> recent() {
        access.requireAdmin("LIST_IMPORTS", null);
        return store.recent();
    }

    public void retry(UUID id) {
        UUID actor = access.requireAdmin("RETRY_IMPORT", id);
        transactions.executeWithoutResult(tx -> {
            boolean current = scans.lockCompletedScan(store.get(id).scanId());
            store.retry(id, actor, current);
        });
    }

    /** One committed transition per claim. No provider read occurs inside a write transaction. */
    public boolean runOneItem() {
        var claim = store.claim();
        if (claim.isEmpty()) return false;
        var item = claim.get();
        try {
            if (!access.isAdmin(item.actor())) {
                store.fail(item, "ACCESS_DENIED");
                return true;
            }
            if (item.serviceId() == null) register(item);
            else enqueue(item);
        } catch (SourceClientException e) {
            store.fail(item, e.failureType().name());
        } catch (CatalogConflictException e) {
            store.fail(item, e.code());
        } catch (CatalogRepositoryValidationException e) {
            store.fail(item, e.code());
        } catch (DataIntegrityViolationException e) {
            store.fail(item, "CATALOG_CONFLICT");
        } catch (ResponseStatusException e) {
            store.fail(item, "STALE_SCAN");
        } catch (RuntimeException e) {
            store.fail(item, "IMPORT_FAILED");
        }
        return true;
    }

    private void register(Claim item) {
        var entry = item.entry();
        var current = clients.forProvider(item.provider()).refresh(entry);
        if (!entry.equals(current) || current.archived() || current.empty() || current.fork()
                || current.defaultBranch() == null) {
            store.fail(item, "SOURCE_CHANGED");
            return;
        }
        var validated = catalog.validateRegistration(new RegisterServiceCommand(item.name(), item.provider().name(),
                entry.repositoryUrl(), entry.projectId(), entry.defaultBranch(), item.groupId(), true));
        transactions.executeWithoutResult(tx -> {
            if (!authorized(item)) return;
            scans.requireImportable(item.scanId());
            var service = catalog.registerValidated(validated);
            store.recordRegistration(item.id(), service.id());
        });
    }

    private void enqueue(Claim item) {
        var service = catalog.findService(item.serviceId()).orElseThrow();
        if (!service.active() || service.provider() != item.provider()
                || service.providerProjectId() != item.entry().projectId()
                || !service.indexedBranch().equals(item.entry().defaultBranch())
                || !service.repositoryUrl().equals(item.entry().repositoryUrl())) {
            store.fail(item, "SOURCE_CHANGED");
            return;
        }
        var prepared = indexing.prepareInitial(service);
        transactions.executeWithoutResult(tx -> {
            if (!authorized(item)) return;
            scans.lockCompletedScan(item.scanId());
            store.enqueue(item, prepared);
        });
    }

    private boolean authorized(Claim item) {
        if (!store.lock(item)) return false;
        if (access.isAdmin(item.actor())) return true;
        store.fail(item, "ACCESS_DENIED");
        return false;
    }
}
