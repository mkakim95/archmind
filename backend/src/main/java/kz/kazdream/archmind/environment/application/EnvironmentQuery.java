package kz.kazdream.archmind.environment.application;

import java.util.*;
import kz.kazdream.archmind.environment.application.EnvironmentProjection.Gap;
import kz.kazdream.archmind.environment.domain.InputRevision;
import kz.kazdream.archmind.environment.infrastructure.persistence.JdbcEnvironmentStore;
import kz.kazdream.archmind.indexing.domain.analysis.*;
import kz.kazdream.archmind.source.application.port.in.SourceLinkPort;
import kz.kazdream.archmind.source.domain.RepositoryCoordinates;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Structured environment reads deliberately bypass repository-wide vector and text retrieval. */
@Service
@Transactional(isolation = Isolation.REPEATABLE_READ, readOnly = true)
public class EnvironmentQuery {
    public record Option(String environment, String revision, String status, List<JdbcEnvironmentStore.Member> services) {}
    public record Citation(UUID repositoryId, String commitSha, String path, int startLine, int endLine,
                           String analyzerName, String analyzerVersion, String url) {}
    public record Declaration(UUID serviceId, String property, String destination, List<Citation> origins) {}
    public record Page(String environment, String revision, List<InputRevision> inputs, List<Declaration> edges,
                       List<Gap> coverage, String nextCursor) {}
    public record Turn(UUID sessionId, UUID turnId, Page page) {}

    private final EnvironmentRefresh refresh;
    private final JdbcEnvironmentStore store;
    private final SourceLinkPort links;

    public EnvironmentQuery(EnvironmentRefresh refresh, JdbcEnvironmentStore store, SourceLinkPort links) {
        this.refresh = refresh;
        this.store = store;
        this.links = links;
    }

    public List<Option> list() {
        return refresh.keys().stream().map(key -> {
            var current = refresh.current(key);
            String status = current.map(p -> p.coverage().isEmpty() ? "READY" : "INCOMPLETE")
                    .orElseGet(() -> refresh.requested(key).isPresent() ? "PENDING" : "INCOMPLETE");
            return new Option(key, current.map(EnvironmentProjection::revision).orElse(null), status, store.members(key));
        }).toList();
    }

    public Page graph(String key, String revision, UUID service, String cursor, int limit, String q, String destination) {
        var projection = refresh.current(key).filter(p -> p.revision().equals(revision))
                .orElseThrow(EnvironmentQuery::changed);
        return page(projection, service, cursor, limit, q, destination);
    }

    private Page page(EnvironmentProjection p, UUID service, String cursor, int limit, String q, String destination) {
        if (limit < 1 || limit > 200 || q.length() > 256 || destination.length() > 512)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        var material = new StringBuilder();
        AnalysisInput.append(material, p.environment(), p.revision(), String.valueOf(service), q, destination);
        String prefix = ContentDigest.sha256(material.toString()) + ".";
        if (cursor != null && (!cursor.startsWith(prefix) || !cursor.substring(prefix.length()).matches("[0-9]{1,8}")))
            throw changed();
        int start = cursor == null ? 0 : Integer.parseInt(cursor.substring(prefix.length()));
        String search = q.strip().toLowerCase(Locale.ROOT);
        var matches = p.edges().stream().filter(e -> service == null || service.equals(e.serviceId()))
                .filter(e -> destination.isEmpty() || destination.equals(e.destination()))
                .filter(e -> e.property().contains(search) || e.destination().contains(search)).toList();
        if (start > matches.size()) throw changed();
        int end = Math.min(start + limit, matches.size());
        var sources = new HashMap<UUID, RepositoryCoordinates>();
        for (var input : p.inputs()) sources.put(input.repositoryId(), store.source(input).coordinates());
        var edges = matches.subList(start, end).stream().map(e -> new Declaration(e.serviceId(), e.property(),
                e.destination(), e.origins().stream().map(o -> {
                    var source = sources.get(o.repositoryId());
                    return new Citation(o.repositoryId(), o.commitSha(), o.path(), o.startLine(), o.endLine(),
                            o.analyzerName(), o.analyzerVersion(), links.create(source.provider(), source.repositoryUrl(),
                            o.commitSha(), o.path(), o.startLine(), o.endLine()));
                }).toList())).toList();
        var gaps = p.coverage().stream().filter(g -> service == null || service.equals(g.serviceId())).toList();
        if (service != null && gaps.isEmpty() && p.edges().stream().noneMatch(e -> service.equals(e.serviceId())))
            gaps = List.of(new Gap(service, "MISSING_BINDING"));
        return new Page(p.environment(), p.revision(), p.inputs(), edges, gaps, end < matches.size() ? prefix + end : null);
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public Turn ask(String key, String revision, UUID service, String question, UUID sessionId) {
        if (service == null || !"DESTINATIONS".equals(question))
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "Unsupported environment question");
        var page = graph(key, revision, service, null, 200, "", "");
        if (page.nextCursor() != null) throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT);
        UUID session = sessionId == null ? UUID.randomUUID() : sessionId;
        UUID turn = UUID.randomUUID();
        if (!store.saveTurn(turn, session, key, revision, service, sessionId != null)) throw changed();
        return new Turn(session, turn, page);
    }

    public Turn turn(String key, String revision, UUID id) {
        var saved = store.turn(id, key, revision).orElseThrow(EnvironmentQuery::changed);
        var current = refresh.current(key).orElseThrow(EnvironmentQuery::changed);
        var historical = store.read(key, revision, false).orElseThrow(EnvironmentQuery::changed);
        // A retained citation is never a way around a retired or replaced source.
        for (var i : historical.inputs()) {
            if (current.inputs().stream().noneMatch(c -> c.repositoryId().equals(i.repositoryId())
                    && c.branchId().equals(i.branchId()))) throw changed();
        }
        return new Turn(saved.sessionId(), id, page(historical, saved.serviceId(), null, 200, "", ""));
    }

    private static ResponseStatusException changed() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "Refresh the selected environment revision");
    }
}
