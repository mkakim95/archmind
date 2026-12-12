package kz.kazdream.archmind.servicecatalog.infrastructure.persistence;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import kz.kazdream.archmind.servicecatalog.application.CatalogConflictException;
import kz.kazdream.archmind.servicecatalog.application.port.out.BranchIndexingPort.InitialIndex;
import kz.kazdream.archmind.servicecatalog.application.port.out.BranchIndexingPort.Observation;
import kz.kazdream.archmind.source.application.port.out.RepositoryDiscoveryClient.Entry;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;

@Repository
public class JdbcImportStore {
    private final JdbcTemplate jdbc;

    public JdbcImportStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record Summary(UUID id, UUID scanId) {}
    public record Item(@JsonFormat(shape = JsonFormat.Shape.STRING) long projectId,
            String name, String state, UUID serviceId, UUID jobId,
                       String jobStatus, String errorCode) {}
    public record Receipt(UUID id, UUID scanId, List<Item> items) {}
    public record Claim(UUID id, UUID lease, UUID actor, UUID scanId, UUID serviceId, String name,
                        SourceProvider provider, UUID groupId, Entry entry) {}

    public List<Summary> recent() {
        return jdbc.query("SELECT id,scan_id FROM discovery_import ORDER BY created_at DESC LIMIT 20",
                (rs, row) -> new Summary(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)));
    }

    public Receipt get(UUID id) {
        UUID scanId = jdbc.queryForList("SELECT scan_id FROM discovery_import WHERE id=?", UUID.class, id)
                .stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return new Receipt(id, scanId, jdbc.query("""
                SELECT i.*, j.status FROM discovery_import_item i LEFT JOIN indexing_job j ON j.id=i.job_id
                WHERE i.import_id=? ORDER BY project_id
                """, (rs, row) -> new Item(rs.getLong("project_id"), rs.getString("name"),
                rs.getString("state"), rs.getObject("service_id", UUID.class), rs.getObject("job_id", UUID.class),
                rs.getString("status"), rs.getString("error_code")), id));
    }

    /** Concurrent duplicates wait for the first transaction to either commit all items or roll back. */
    public UUID reserve(UUID id, UUID actor, UUID scan, String key, String hash) {
        if (jdbc.update("""
                INSERT INTO discovery_import(id,actor,scan_id,request_key,request_hash) VALUES (?,?,?,?,?)
                ON CONFLICT (actor,request_key) DO NOTHING
                """, id, actor, scan, key, hash) == 1) return id;
        return jdbc.queryForList("""
                SELECT id FROM discovery_import WHERE actor=? AND request_key=? AND request_hash=?
                """, UUID.class, actor, key, hash).stream().findFirst().orElseThrow(() ->
                new CatalogConflictException("KEY_REUSED", "Request key was already used for a different selection"));
    }

    public void add(UUID id, UUID scan, long project, String override) {
        int count = jdbc.update("""
                INSERT INTO discovery_import_item(import_id, project_id, name)
                SELECT ?, project_id, coalesce(nullif(?,''), split_part(full_name,'/',-1))
                FROM discovery_entry WHERE scan_id=? AND project_id=? AND
                    (decision='NEW' OR (decision='NAME_CONFLICT' AND ? <> ''))
                """, id, override, scan, project, override);
        if (count != 1) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid selection");
    }

    public void retry(UUID id, UUID actor, boolean current) {
        jdbc.update("""
                UPDATE discovery_import_item i SET state=CASE WHEN service_id IS NULL THEN 'PENDING' ELSE 'REGISTERED' END,
                    error_code=null, updated_at=now()
                FROM discovery_import b WHERE b.id=i.import_id AND b.id=? AND b.actor=? AND i.state='FAILED'
                    AND (? OR i.service_id IS NOT NULL)
                """, id, actor, current);
    }

    public Optional<Claim> claim() {
        return jdbc.query("""
                WITH candidate AS (
                    SELECT id FROM discovery_import_item
                    WHERE state IN ('PENDING','REGISTERED') AND (lease_until IS NULL OR lease_until<now())
                    ORDER BY updated_at, id LIMIT 1 FOR UPDATE SKIP LOCKED
                ), claimed AS (
                    UPDATE discovery_import_item i SET lease=gen_random_uuid(),lease_until=now()+interval '2 minutes'
                    FROM candidate c WHERE i.id=c.id RETURNING i.*
                )
                SELECT i.*, b.actor, b.scan_id, s.provider, s.target_group_id, e.full_name, e.repository_url,
                       e.default_branch, e.archived, e.empty, e.fork
                FROM claimed i JOIN discovery_import b ON b.id=i.import_id
                JOIN discovery_scan a ON a.id=b.scan_id JOIN discovery_subscription s ON s.id=a.subscription_id
                JOIN discovery_entry e ON e.scan_id=b.scan_id AND e.project_id=i.project_id
                """, (rs, row) -> new Claim(rs.getObject("id", UUID.class), rs.getObject("lease", UUID.class),
                rs.getObject("actor", UUID.class), rs.getObject("scan_id", UUID.class),
                rs.getObject("service_id", UUID.class), rs.getString("name"), SourceProvider.valueOf(rs.getString("provider")),
                rs.getObject("target_group_id", UUID.class), new Entry(rs.getLong("project_id"), rs.getString("full_name"),
                rs.getString("repository_url"), rs.getString("default_branch"), rs.getBoolean("archived"),
                rs.getBoolean("empty"), rs.getBoolean("fork")))).stream().findFirst();
    }

    public boolean lock(Claim item) {
        return !jdbc.queryForList("""
                SELECT id FROM discovery_import_item WHERE id=? AND lease=? AND lease_until>now() FOR UPDATE
                """, UUID.class, item.id(), item.lease()).isEmpty();
    }

    public void recordRegistration(UUID itemId, UUID serviceId) {
        jdbc.update("""
                UPDATE discovery_import_item SET state='REGISTERED', service_id=?, lease=null, lease_until=null,
                    updated_at=now() WHERE id=?
                """, serviceId, itemId);
    }

    public void enqueue(Claim item, InitialIndex prepared) {
        // Serialize with publication and webhook acceptance. A webhook may already
        // have queued or even published this head since registration committed.
        var branch = jdbc.queryForObject("""
                SELECT b.id FROM service_catalog_entry c JOIN repository_branch b ON b.id=c.indexed_branch_id
                JOIN registered_service r ON r.id=c.service_id
                WHERE c.service_id=? AND c.provider=? AND c.provider_project_id=? AND b.name=? AND r.status='ACTIVE'
                FOR NO KEY UPDATE OF c,b
                """, UUID.class, item.serviceId(), item.provider().name(), item.entry().projectId(), item.entry().defaultBranch());
        UUID job = jdbc.queryForList("""
                SELECT j.id FROM indexing_job j JOIN indexed_commit ic ON ic.id=j.indexed_commit_id
                JOIN repository_branch b ON b.id=ic.branch_id
                WHERE b.id=? AND ic.commit_sha=? AND j.job_type='FULL' AND j.cancel_requested_at IS NULL
                  AND (j.status IN ('ACCEPTED','RUNNING','RETRYABLE')
                       OR (j.status='COMPLETED' AND b.head_commit_sha=ic.commit_sha))
                """, UUID.class, branch, prepared.sha()).stream().findFirst().orElseGet(prepared.accept());
        jdbc.update("""
                UPDATE discovery_import_item SET state='QUEUED',job_id=?,lease=null,lease_until=null,updated_at=now()
                WHERE id=?
                """, job, item.id());
    }

    public void fail(Claim item, String code) {
        jdbc.update("""
                UPDATE discovery_import_item SET state='FAILED',error_code=?,lease=null,lease_until=null,updated_at=now()
                WHERE id=? AND lease=?
                """, code, item.id(), item.lease());
    }

    public record BranchCheck(UUID serviceId, Instant dueAt) {}

    public Optional<BranchCheck> nextBranch(long seconds) {
        return jdbc.query("""
                INSERT INTO branch_head_check(service_id,due_at)
                SELECT r.id, now() + make_interval(secs => ? * (0.9+random()*0.2))
                FROM registered_service r JOIN service_catalog_entry c ON c.service_id=r.id
                LEFT JOIN branch_head_check h ON h.service_id=r.id
                WHERE r.status='ACTIVE' AND (h.due_at IS NULL OR h.due_at<=now())
                ORDER BY h.due_at NULLS FIRST,r.id LIMIT 1
                ON CONFLICT (service_id) DO UPDATE SET due_at=excluded.due_at, checked_at=NULL
                WHERE branch_head_check.due_at<=now() RETURNING service_id, due_at
                """, (rs, n) -> new BranchCheck(rs.getObject(1, UUID.class), rs.getTimestamp(2).toInstant()),
                seconds).stream().findFirst();
    }

    // The reserved deadline fences late completions from a previous poll.
    public void branchResult(BranchCheck check, Observation sample) {
        jdbc.update("""
                UPDATE branch_head_check h
                SET checked_at=now(), error_code=NULL, observed_repository_id=c.repository_id,
                    observed_branch_id=c.indexed_branch_id, observed_sha=?, observed_at=?
                FROM service_catalog_entry c JOIN registered_service r ON r.id=c.service_id
                WHERE h.service_id=c.service_id AND r.status='ACTIVE' AND h.service_id=? AND h.due_at=?
                  AND c.repository_id=? AND c.indexed_branch_id=?
                  AND (h.observed_at IS NULL OR h.observed_at < ?)
                """, sample.sha(), Timestamp.from(sample.sampledAt()), check.serviceId(), Timestamp.from(check.dueAt()),
                sample.repositoryId(), sample.branchId(), Timestamp.from(sample.sampledAt()));
    }

    public void branchFailure(BranchCheck check, String code) {
        jdbc.update("UPDATE branch_head_check SET checked_at=now(),error_code=? WHERE service_id=? AND due_at=?",
                code, check.serviceId(), Timestamp.from(check.dueAt()));
    }
}
