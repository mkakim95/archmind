package kz.kazdream.archmind.retrieval.infrastructure.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import kz.kazdream.archmind.retrieval.application.port.in.FactLookup;
import kz.kazdream.archmind.source.application.port.in.SourceLinkPort;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcFactLookup implements FactLookup {
    private static final int PAGE_SIZE = 25;
    private static final String SEARCH = """
            SELECT f.*, CASE WHEN lower(name) = lower(:q) THEN 0
                             WHEN lower(name) LIKE lower(:prefix) ESCAPE '!' THEN 1 ELSE 2 END AS rank
            FROM fact_search_entry f
            WHERE lower(name) LIKE lower(:contains) ESCAPE '!'
            ORDER BY rank, lower(name), service_name, kind, id
            LIMIT :limit OFFSET :offset
            """;
    // Enrich only the selected page. Keep one independently attributable example per role.
    private static final String WITH_USAGES = """
            SELECT hit.*, u.relation_type, u.symbol, u.commit_sha AS usage_sha,
                   u.file_path AS usage_path, u.start_line AS usage_start, u.end_line AS usage_end
            FROM (%s) hit
            LEFT JOIN LATERAL (
                SELECT DISTINCT ON (r.relation_type) r.relation_type, actor.display_name AS symbol,
                       e.commit_sha, e.file_path, e.start_line, e.end_line
                FROM architecture_relation r
                JOIN architecture_node actor ON actor.id = r.source_node_id
                JOIN architecture_relation_evidence link ON link.relation_id = r.id
                JOIN fact_search_evidence e ON e.id = link.evidence_id
                WHERE r.target_node_id = hit.id AND r.service_id = hit.service_id
                  AND r.relation_type IN ('READS_TABLE', 'WRITES_TABLE', 'PRODUCES_EVENT',
                                          'CONSUMES_EVENT', 'EXPOSES_API')
                  AND EXISTS (
                      SELECT 1 FROM architecture_node_evidence a
                      JOIN fact_search_evidence ae ON ae.id = a.evidence_id
                      WHERE a.node_id = actor.id
                  )
                ORDER BY r.relation_type, e.confidence DESC, e.file_path, e.start_line, e.id, r.id
            ) u ON TRUE
            ORDER BY hit.rank, lower(hit.name), hit.service_name, hit.kind, hit.id, u.relation_type
            """;
    private final JdbcClient jdbc;
    private final SourceLinkPort links;

    public JdbcFactLookup(JdbcClient jdbc, SourceLinkPort links) {
        this.jdbc = jdbc;
        this.links = links;
    }

    @Override
    public Page search(String query, int offset) {
        if (query.isBlank()) return new Page(List.of(), false);
        String literal = query.replace("!", "!!").replace("%", "!%").replace("_", "!_");
        var facts = read(jdbc.sql(WITH_USAGES.formatted(SEARCH))
                .param("q", query).param("prefix", literal + "%").param("contains", "%" + literal + "%")
                .param("limit", PAGE_SIZE + 1).param("offset", offset));
        return new Page(facts.stream().limit(PAGE_SIZE).toList(), facts.size() > PAGE_SIZE);
    }

    @Override
    public Optional<Fact> find(UUID id) {
        return read(jdbc.sql(WITH_USAGES.formatted(
                "SELECT f.*, 0 AS rank FROM fact_search_entry f WHERE id = :id AND kind <> 'SERVICE'"))
                .param("id", id)).stream().findFirst();
    }

    private List<Fact> read(JdbcClient.StatementSpec statement) {
        return statement.query(rs -> {
            var facts = new LinkedHashMap<UUID, Fact>();
            while (rs.next()) {
                UUID id = rs.getObject("id", UUID.class);
                Fact fact = facts.get(id);
                if (fact == null) {
                    fact = new Fact(id, rs.getString("kind"), rs.getString("name"),
                            rs.getObject("service_id", UUID.class), rs.getString("service_name"),
                            rs.getObject("repository_id", UUID.class),
                            source(rs, "commit_sha", "file_path", "start_line", "end_line"), new ArrayList<>());
                    facts.put(id, fact);
                }
                if (rs.getString("relation_type") != null) {
                    fact.usages().add(new Usage(rs.getString("relation_type"), rs.getString("symbol"),
                            source(rs, "usage_sha", "usage_path", "usage_start", "usage_end")));
                }
            }
            return List.copyOf(facts.values());
        });
    }

    private Source source(ResultSet rs, String shaColumn, String pathColumn, String startColumn, String endColumn)
            throws SQLException {
        var provider = SourceProvider.of(rs.getString("provider"));
        String remote = rs.getString("remote_uri");
        String sha = rs.getString(shaColumn);
        String path = rs.getString(pathColumn);
        Integer start = rs.getObject(startColumn, Integer.class);
        Integer end = rs.getObject(endColumn, Integer.class);
        String url;
        try {
            url = path == null ? links.commit(provider, remote, sha) : links.create(provider, remote, sha, path, start, end);
        } catch (IllegalArgumentException unsupportedPath) {
            // Even a repository path the provider cannot link to retains its immutable coordinates.
            url = null;
        }
        return new Source(sha, path, start, end, url);
    }
}
