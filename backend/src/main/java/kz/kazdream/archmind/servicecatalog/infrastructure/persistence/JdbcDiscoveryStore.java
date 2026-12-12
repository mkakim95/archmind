package kz.kazdream.archmind.servicecatalog.infrastructure.persistence;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.ToIntFunction;
import kz.kazdream.archmind.servicecatalog.application.DiscoveryDecision;
import kz.kazdream.archmind.servicecatalog.application.DiscoveryService.Item;
import kz.kazdream.archmind.servicecatalog.application.DiscoveryService.Preview;
import kz.kazdream.archmind.servicecatalog.application.DiscoveryService.Subscription;
import kz.kazdream.archmind.source.application.port.out.RepositoryDiscoveryClient.Entry;
import kz.kazdream.archmind.source.application.port.out.RepositoryDiscoveryClient.Page;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;

@Repository
public class JdbcDiscoveryStore {
    private static final String SCAN = """
            SELECT s.*, (s.state='COMPLETE' AND sub.enabled AND NOT EXISTS (
                SELECT 1 FROM discovery_scan newer
                WHERE newer.subscription_id=sub.id AND newer.sequence_no>s.sequence_no
            )) AS importable
            FROM discovery_scan s JOIN discovery_subscription sub ON sub.id=s.subscription_id WHERE s.id=?
            """;
    private final JdbcTemplate jdbc;

    public JdbcDiscoveryStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public UUID create(SourceProvider provider, String namespace, UUID group, int hours, boolean enabled, UUID actor) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO discovery_subscription(id,provider,namespace,target_group_id,interval_hours,enabled,actor)
                VALUES (?,?,?,?,?,?,?)
                """, id, provider.name(), namespace, group, hours, enabled, actor);
        return id;
    }

    public void enable(UUID id, boolean enabled, UUID actor) {
        if (jdbc.update("UPDATE discovery_subscription SET enabled=?, actor=? WHERE id=?", enabled, actor, id) == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        if (!enabled) {
            jdbc.update("""
                    UPDATE discovery_scan SET state='FAILED',failure_code='PAUSED',finished_at=now(),
                        lease=NULL,lease_until=NULL
                    WHERE subscription_id=? AND state IN ('QUEUED','RUNNING','RETRYABLE')
                    """, id);
        }
    }

    public List<Subscription> subscriptions(ToIntFunction<UUID> inherited) {
        return jdbc.query("""
                SELECT sub.*, latest.id AS latest_id, latest.state, latest.failure_code,
                    (SELECT id FROM discovery_scan WHERE subscription_id=sub.id AND state='COMPLETE'
                     ORDER BY sequence_no DESC LIMIT 1) AS complete_id
                FROM discovery_subscription sub
                LEFT JOIN LATERAL (SELECT id,state,failure_code FROM discovery_scan
                    WHERE subscription_id=sub.id ORDER BY sequence_no DESC LIMIT 1) latest ON true
                ORDER BY sub.provider,sub.namespace
                """, (rs, n) -> {
            UUID group = rs.getObject("target_group_id", UUID.class);
            return new Subscription(rs.getObject("id", UUID.class), rs.getString("provider"),
                    rs.getString("namespace"), group, inherited.applyAsInt(group), rs.getInt("interval_hours"),
                    rs.getBoolean("enabled"), rs.getTimestamp("next_due_at").toInstant(),
                    rs.getObject("latest_id", UUID.class), rs.getString("state"),
                    rs.getObject("complete_id", UUID.class), rs.getString("failure_code"));
        });
    }

    public Preview preview(UUID id, int offset, int limit) {
        return jdbc.query(SCAN, (rs, n) -> {
            var finished = rs.getObject("finished_at", OffsetDateTime.class);
            var items = jdbc.query("""
                    SELECT * FROM discovery_entry WHERE scan_id=? ORDER BY project_id LIMIT ? OFFSET ?
                    """, (row, i) -> new Item(row.getLong("project_id"), row.getString("full_name"),
                    row.getString("repository_url"), row.getString("default_branch"), row.getBoolean("archived"),
                    row.getBoolean("empty"), row.getBoolean("fork"), row.getString("decision"),
                    List.of((String[]) row.getArray("reasons").getArray())), id, limit, offset);
            return new Preview(id, rs.getObject("subscription_id", UUID.class), rs.getString("state"),
                    rs.getString("failure_code"), rs.getBoolean("importable"), rs.getLong("item_count"),
                    rs.getTimestamp("created_at").toInstant(), finished == null ? null : finished.toInstant(), items);
        }, id).stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    /** Caller keeps this transaction open until the import write commits. The target group FK is restrictive. */
    public void requireImportable(UUID scanId) {
        if (!lockCompletedScan(scanId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Discovery preview superseded");
        }
    }

    /** Registered items no longer depend on preview freshness. Pausing still stops their admission. */
    public boolean lockCompletedScan(UUID scanId) {
        // Acquire the lock first, then take a fresh READ COMMITTED snapshot after any concurrent enqueue.
        var locked = jdbc.queryForList("""
                SELECT sub.id FROM discovery_subscription sub JOIN discovery_scan s ON sub.id=s.subscription_id
                WHERE s.id=? AND sub.enabled AND s.state='COMPLETE' FOR UPDATE OF sub
                """, UUID.class, scanId);
        if (locked.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Discovery preview unavailable");
        }
        return jdbc.queryForObject(SCAN, (rs, i) -> rs.getBoolean("importable"), scanId);
    }

    public UUID enqueue(UUID subscription, UUID actor) {
        var enabled = jdbc.queryForList("SELECT enabled FROM discovery_subscription WHERE id=? FOR UPDATE",
                Boolean.class, subscription);
        if (enabled.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        if (!enabled.getFirst()) throw new ResponseStatusException(HttpStatus.CONFLICT, "Subscription paused");
        var live = jdbc.queryForList("""
                SELECT id FROM discovery_scan WHERE subscription_id=? AND state IN ('QUEUED','RUNNING','RETRYABLE')
                """, UUID.class, subscription);
        if (!live.isEmpty()) return live.getFirst();
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO discovery_scan(id,subscription_id,actor,state) VALUES (?,?,?,'QUEUED')",
                id, subscription, actor);
        jdbc.update("""
                UPDATE discovery_subscription SET next_due_at=now()+interval_hours * interval '1 hour' WHERE id=?
                """, subscription);
        return id;
    }

    public void scheduleDue() {
        jdbc.query("""
                SELECT id,actor FROM discovery_subscription sub WHERE enabled AND next_due_at<=now()
                    AND NOT EXISTS (SELECT 1 FROM discovery_scan WHERE subscription_id=sub.id
                                    AND state IN ('QUEUED','RUNNING','RETRYABLE'))
                ORDER BY next_due_at LIMIT 1 FOR UPDATE SKIP LOCKED
                """, (rs, i) -> enqueue(rs.getObject("id", UUID.class), rs.getObject("actor", UUID.class)));
    }

    public record Claim(UUID id, UUID lease, UUID actor, SourceProvider provider, String namespace,
            String cursor, int failures, Long expectedTotal, long count, int pages) {}

    public Claim claim() {
        return jdbc.query("""
                WITH ready AS (
                    SELECT s.id,sub.provider,sub.namespace FROM discovery_scan s
                    JOIN discovery_subscription sub ON sub.id=s.subscription_id
                    WHERE sub.enabled AND ((s.state IN ('QUEUED','RETRYABLE') AND s.retry_at<=now())
                        OR (s.state='RUNNING' AND s.lease_until<=now()))
                    ORDER BY s.retry_at,s.sequence_no LIMIT 1 FOR UPDATE OF s SKIP LOCKED
                )
                UPDATE discovery_scan s SET state='RUNNING',lease=gen_random_uuid(),lease_until=now()+interval '2 minutes'
                FROM ready WHERE s.id=ready.id RETURNING s.*,ready.provider,ready.namespace
                """, (rs, i) -> new Claim(rs.getObject("id", UUID.class), rs.getObject("lease", UUID.class),
                rs.getObject("actor", UUID.class), SourceProvider.valueOf(rs.getString("provider")),
                rs.getString("namespace"), rs.getString("cursor"), rs.getInt("failures"),
                rs.getObject("expected_total", Long.class), rs.getLong("item_count"), rs.getInt("page_count")))
                .stream().findFirst().orElse(null);
    }

    public void defer(Claim claim, String code, long delay) {
        release(claim, code, delay, 0);
    }

    public void fail(Claim claim, String code, Long delay) {
        release(claim, code, delay, 1);
    }

    private void release(Claim claim, String code, Long delay, int failures) {
        jdbc.update("""
                UPDATE discovery_scan SET state=?,failure_code=?,failures=failures+?,lease=NULL,lease_until=NULL,
                    finished_at=CASE WHEN ? THEN now() END,retry_at=now()+? * interval '1 second'
                WHERE id=? AND lease=?
                """, delay == null ? "FAILED" : "RETRYABLE", code, failures, delay == null, delay == null ? 0L : delay,
                claim.id(), claim.lease());
    }

    public void commitPage(Claim claim, Page page) {
        Long total = claim.expectedTotal() == null ? page.totalCount() : claim.expectedTotal();
        long count = claim.count() + page.items().size();
        boolean last = page.nextCursor() == null;
        if (count > 50_000 || total != null && total > 50_000 || !last && claim.pages() >= 1999) {
            fail(claim, "SCAN_LIMIT", null);
            return;
        }
        if (page.items().size() > 50 || (total != null && (count > total || last && count != total
                || page.totalCount() != null && !total.equals(page.totalCount())))
                || !last && (page.items().isEmpty() || page.nextCursor().isBlank() || page.nextCursor().length() > 512)) {
            fail(claim, "MALFORMED_RESPONSE", null);
            return;
        }
        // Fence stale workers before inserting anything. A duplicate project rolls back this whole transaction.
        int updated = jdbc.update("""
                UPDATE discovery_scan SET state=?,cursor=?,expected_total=?,item_count=?,lease=NULL,lease_until=NULL,
                    page_count=page_count+1,failures=0,failure_code=NULL,retry_at=now(),
                    finished_at=CASE WHEN ? THEN now() END
                WHERE id=? AND lease=? AND lease_until>now()
                """, last ? "COMPLETE" : "QUEUED", page.nextCursor(), total, count, last, claim.id(), claim.lease());
        if (updated == 0) return;
        if (!last) {
            jdbc.update("INSERT INTO discovery_cursor(scan_id,cursor) VALUES (?,?)", claim.id(), page.nextCursor());
        }
        for (Entry entry : page.items()) insert(claim, entry);
    }

    private void insert(Claim claim, Entry entry) {
        var match = jdbc.query("""
                SELECT s.display_name,r.remote_uri,b.name,s.status='ACTIVE'
                FROM service_catalog_entry c JOIN registered_service s ON s.id=c.service_id
                JOIN source_repository r ON r.id=c.repository_id JOIN repository_branch b ON b.id=c.indexed_branch_id
                WHERE c.provider=? AND c.provider_project_id=?
                """, (rs, i) -> new DiscoveryDecision.Match(rs.getString(1), rs.getString(2), rs.getString(3),
                rs.getBoolean(4)), claim.provider().name(), entry.projectId()).stream().findFirst();
        String key = DiscoveryDecision.defaultName(entry).toLowerCase(Locale.ROOT);
        boolean taken = match.isEmpty() && (key.length() > 200 || jdbc.queryForObject(
                "SELECT EXISTS(SELECT FROM registered_service WHERE stable_key=?)", Boolean.class, key));
        var review = DiscoveryDecision.review(entry, match, taken);
        jdbc.update("""
                INSERT INTO discovery_entry(scan_id,project_id,full_name,repository_url,default_branch,
                    archived,empty,fork,decision,reasons) VALUES (?,?,?,?,?,?,?,?,?,?)
                """, claim.id(), entry.projectId(), entry.fullName(), entry.repositoryUrl(), entry.defaultBranch(),
                entry.archived(), entry.empty(), entry.fork(), review.decision().name(),
                review.reasons().toArray(String[]::new));
    }
}
