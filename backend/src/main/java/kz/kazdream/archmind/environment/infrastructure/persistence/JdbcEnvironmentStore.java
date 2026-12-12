package kz.kazdream.archmind.environment.infrastructure.persistence;

import java.util.*;
import java.util.function.BooleanSupplier;
import kz.kazdream.archmind.environment.application.EnvironmentProjection;
import kz.kazdream.archmind.environment.application.EnvironmentProjection.*;
import kz.kazdream.archmind.environment.domain.InputRevision;
import kz.kazdream.archmind.indexing.domain.analysis.AnalysisInput.Origin;
import kz.kazdream.archmind.source.domain.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@Repository
public class JdbcEnvironmentStore {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;

    public JdbcEnvironmentStore(JdbcClient jdbc, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.tx = tx;
    }

    public record Source(RepositoryCoordinates coordinates, String branch) {}
    public record Claim(String environment, String digest, UUID token) {}

    public Source source(InputRevision input) {
        return jdbc.sql("""
                SELECT c.provider,c.provider_project_id,r.remote_uri,b.name
                FROM service_catalog_entry c JOIN source_repository r ON r.id=c.repository_id
                JOIN repository_branch b ON b.id=c.indexed_branch_id
                WHERE r.id=? AND b.id=?
                """).params(input.repositoryId(), input.branchId()).query((rs, n) ->
                new Source(new RepositoryCoordinates(SourceProvider.of(rs.getString(1)), rs.getLong(2),
                        rs.getString(3)), rs.getString(4))).single();
    }

    public void request(String key, String digest) {
        jdbc.sql("""
                INSERT INTO environment_work(environment,requested)
                SELECT ?,? WHERE NOT EXISTS (SELECT 1 FROM environment_current WHERE environment=? AND digest=?)
                ON CONFLICT(environment) DO UPDATE SET requested=excluded.requested,token=NULL,lease_until=NULL,
                    attempts=0,retry_at=now() WHERE environment_work.requested<>excluded.requested
                """).params(key, digest, key, digest).update();
    }

    public void cancel(String key) {
        jdbc.sql("DELETE FROM environment_work WHERE environment=?").param(key).update();
    }

    public Optional<Claim> claim() {
        return jdbc.sql("""
                UPDATE environment_work SET token=gen_random_uuid(),lease_until=now()+interval '5 minutes',
                    attempts=attempts+1
                WHERE environment=(SELECT environment FROM environment_work
                    WHERE retry_at<=now() AND (token IS NULL OR lease_until<=now())
                    ORDER BY retry_at,environment LIMIT 1 FOR UPDATE SKIP LOCKED)
                RETURNING environment,requested,token
                """).query((rs, n) -> new Claim(rs.getString(1), rs.getString(2), rs.getObject(3, UUID.class))).optional();
    }

    public void release(Claim claim, boolean retry) {
        String sql = retry ? """
                UPDATE environment_work SET token=NULL,lease_until=NULL,
                    retry_at=now()+least(attempts,30)*interval '10 seconds' WHERE token=?
                """ : "DELETE FROM environment_work WHERE token=?";
        jdbc.sql(sql).param(claim.token()).update();
    }

    public void publish(Claim claim, EnvironmentProjection projection, BooleanSupplier stillCurrent) {
        tx.executeWithoutResult(status -> {
            var repos = projection.inputs().stream().map(InputRevision::repositoryId).toList();
            jdbc.sql("""
                    SELECT c.repository_id FROM service_catalog_entry c
                    JOIN registered_service s ON s.id=c.service_id JOIN source_repository r ON r.id=c.repository_id
                    JOIN repository_branch b ON b.id=c.indexed_branch_id
                    WHERE c.repository_id IN (:repos) ORDER BY c.repository_id FOR SHARE OF c,s,r,b
                    """).param("repos", repos).query(UUID.class).list();
            jdbc.sql("SELECT id FROM environment_binding WHERE environment=? ORDER BY id FOR SHARE")
                    .param(claim.environment()).query(UUID.class).list();
            if (!jdbc.sql("""
                    SELECT token FROM environment_work WHERE token=? AND requested=? AND environment=?
                    AND lease_until>clock_timestamp() FOR UPDATE
                    """).params(claim.token(), projection.revision(), projection.environment()).query(UUID.class)
                    .optional().isPresent()) return;
            if (stillCurrent.getAsBoolean()) {
                save(projection);
                jdbc.sql("""
                        INSERT INTO environment_current VALUES (?,?)
                        ON CONFLICT(environment) DO UPDATE SET digest=excluded.digest
                        """).params(projection.environment(), projection.revision()).update();
            }
            release(claim, false);
        });
    }

    private void save(EnvironmentProjection p) {
        String digest = p.revision();
        if (jdbc.sql("""
                INSERT INTO environment_revision(digest,environment,coverage,journeys)
                VALUES (?,?,CAST(? AS jsonb),CAST(? AS jsonb)) ON CONFLICT DO NOTHING
                """).params(digest, p.environment(), JSON.writeValueAsString(p.coverage()),
                        JSON.writeValueAsString(p.journeys())).update() == 0) return;
        for (var i : p.inputs()) {
            jdbc.sql("INSERT INTO environment_input VALUES (?,?,?,?,?)")
                    .params(digest, i.repositoryId(), i.branchId(), i.commitSha(), i.generation()).update();
        }
        int ordinal = 0;
        for (var e : p.edges()) {
            jdbc.sql("INSERT INTO environment_edge VALUES (?,?,?,?,?)")
                    .params(digest, ordinal, e.serviceId(), e.property(), e.destination()).update();
            int position = 0;
            for (var o : e.origins()) {
                jdbc.sql("INSERT INTO environment_origin VALUES (?,?,?,?,?,?,?,?,?,?)")
                        .params(digest, ordinal, position++, o.repositoryId(), o.commitSha(), o.path(),
                                o.startLine(), o.endLine(), o.analyzerName(), o.analyzerVersion()).update();
            }
            ordinal++;
        }
    }

    public Optional<EnvironmentProjection> read(String key, String digest, boolean current) {
        return tx.execute(status -> jdbc.sql("""
                SELECT coverage, journeys FROM environment_revision r WHERE environment=? AND digest=?
                AND (NOT ? OR EXISTS (SELECT 1 FROM environment_current c WHERE c.digest=r.digest))
                """).params(key, digest, current).query((rs, n) -> new String[]{rs.getString(1), rs.getString(2)}).optional().map(json -> {
            var inputs = jdbc.sql("SELECT * FROM environment_input WHERE digest=? ORDER BY repository_id")
                    .param(digest).query((rs, n) -> new InputRevision(rs.getObject(2, UUID.class),
                            rs.getObject(3, UUID.class), rs.getString(4), rs.getLong(5))).list();
            Map<Integer, List<Origin>> origins = new HashMap<>();
            jdbc.sql("SELECT * FROM environment_origin WHERE digest=? ORDER BY ordinal,position").param(digest)
                    .query((rs, n) -> origins.computeIfAbsent(rs.getInt(2), k -> new ArrayList<>())
                            .add(new Origin(rs.getObject(4, UUID.class), rs.getString(5), rs.getString(6),
                                    rs.getInt(7), rs.getInt(8), rs.getString(9), rs.getString(10)))).list();
            var edges = jdbc.sql("SELECT * FROM environment_edge WHERE digest=? ORDER BY ordinal").param(digest)
                    .query((rs, n) -> new Edge(rs.getObject(3, UUID.class), rs.getString(4), rs.getString(5),
                            origins.get(rs.getInt(2)))).list();
            return new EnvironmentProjection(key, digest, inputs, edges, List.of(JSON.readValue(json[0], Gap[].class)),
                    List.of(JSON.readValue(json[1], Journey[].class)));
        }));
    }

    public void prune(Set<String> enabled) {
        if (enabled.isEmpty()) return;
        jdbc.sql("DELETE FROM environment_work WHERE environment NOT IN (:keys)").param("keys", enabled).update();
        jdbc.sql("DELETE FROM environment_current WHERE environment NOT IN (:keys)").param("keys", enabled).update();
        jdbc.sql("""
                DELETE FROM environment_revision WHERE digest IN (
                    SELECT digest FROM environment_revision r WHERE created_at<now()-interval '30 days'
                    AND NOT EXISTS (SELECT 1 FROM environment_current c WHERE c.digest=r.digest)
                    AND NOT EXISTS (SELECT 1 FROM environment_turn t WHERE t.digest=r.digest) LIMIT 50)
                """).update();
    }

    public record Member(UUID id, String name) {}
    public record SavedTurn(UUID sessionId, UUID serviceId, String question) {}

    public List<Member> members(String key) {
        return jdbc.sql("""
                SELECT s.id,s.display_name FROM environment_binding b
                JOIN registered_service s ON s.id=b.application_service_id AND s.status='ACTIVE'
                WHERE b.environment=? ORDER BY s.display_name,s.id
                """).param(key).query((rs, n) -> new Member(rs.getObject(1, UUID.class), rs.getString(2))).list();
    }

    public boolean saveTurn(UUID turn, UUID session, String key, String digest, UUID service, String question, boolean continuation) {
        return jdbc.sql("""
                INSERT INTO environment_turn(id, session_id, environment, digest, service_id, question)
                SELECT ?,?,?,?,?,? WHERE EXISTS (SELECT 1 FROM environment_current WHERE environment=? AND digest=?)
                AND (NOT ? OR EXISTS (SELECT 1 FROM environment_turn WHERE session_id=? AND environment=? AND digest=?))
                """).params(turn, session, key, digest, service, question, key, digest, continuation, session, key, digest).update() == 1;
    }

    public Optional<SavedTurn> turn(UUID id, String key, String digest) {
        return jdbc.sql("SELECT session_id, service_id, question FROM environment_turn WHERE id=? AND environment=? AND digest=?")
                .params(id, key, digest).query((rs, n) -> new SavedTurn(rs.getObject(1, UUID.class),
                        rs.getObject(2, UUID.class), rs.getString(3))).optional();
    }
}
