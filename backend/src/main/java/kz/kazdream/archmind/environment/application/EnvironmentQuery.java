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
    public record Hop(UUID serviceId, String serviceName, String method, String path, List<Citation> evidence) {}
    public record Journey(boolean confirmed, String reason, List<Hop> steps, String endpoint) {}
    public record Page(String environment, String revision, List<InputRevision> inputs, List<Declaration> edges,
                       List<Gap> coverage, String nextCursor, List<Journey> journeys) {}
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
        boolean reverse = destination.startsWith("service:");
        var paths = p.journeys().stream()
                .filter(j -> service == null || service.equals(j.steps().getFirst().serviceId()))
                .filter(j -> destination.isEmpty() || (reverse && j.confirmed()
                        && destination.equals("service:" + j.steps().getLast().serviceId())))
                .filter(j -> reverse && !q.isBlank()
                        ? q.strip().equals(j.endpoint())
                        : (j.endpoint() != null && j.endpoint().toLowerCase(Locale.ROOT).contains(search))
                        || j.steps().stream().anyMatch(h -> h.serviceName().toLowerCase(Locale.ROOT).contains(search)
                        || (h.method() + " " + h.path()).toLowerCase(Locale.ROOT).contains(search)))
                .toList();
        var matches = p.edges().stream().filter(e -> service == null || service.equals(e.serviceId()))
                .filter(e -> destination.isEmpty() || destination.equals(e.destination()))
                .filter(e -> e.property().contains(search) || e.destination().contains(search)).toList();
        int total = paths.size() + matches.size();
        if (start > total) throw changed();
        int end = Math.min(start + limit, total);
        var sources = new HashMap<UUID, RepositoryCoordinates>();
        for (var input : p.inputs()) sources.put(input.repositoryId(), store.source(input).coordinates());
        java.util.function.Function<AnalysisInput.Origin, Citation> cite = o -> {
            var source = sources.get(o.repositoryId());
            return new Citation(o.repositoryId(), o.commitSha(), o.path(), o.startLine(), o.endLine(),
                    o.analyzerName(), o.analyzerVersion(), links.create(source.provider(), source.repositoryUrl(),
                    o.commitSha(), o.path(), o.startLine(), o.endLine()));
        };
        var journeys = paths.subList(Math.min(start, paths.size()), Math.min(end, paths.size())).stream()
                .map(j -> new Journey(j.confirmed(), j.reason(), j.steps().stream().map(h ->
                        new Hop(h.serviceId(), h.serviceName(), h.method(), h.path(),
                                h.evidence().stream().map(cite).toList())).toList(), j.endpoint())).toList();
        var edges = matches.subList(Math.max(0, start - paths.size()), Math.max(0, end - paths.size())).stream()
                .map(e -> new Declaration(e.serviceId(), e.property(), e.destination(),
                        e.origins().stream().map(cite).toList())).toList();
        var gaps = p.coverage().stream().filter(g -> service == null || service.equals(g.serviceId())).toList();
        if (service != null && paths.isEmpty() && gaps.isEmpty() && p.edges().stream().noneMatch(e -> service.equals(e.serviceId())))
            gaps = List.of(new Gap(service, "MISSING_BINDING"));
        return new Page(p.environment(), p.revision(), p.inputs(), edges, gaps, end < total ? prefix + end : null, journeys);
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public Turn ask(String key, String revision, UUID service, String question, UUID sessionId) {
        if (service == null || question == null || question.length() > 269
                || !(question.equals("DESTINATIONS") || question.matches(
                        "HTTP_CALLERS( (GET|HEAD|POST|PUT|DELETE|PATCH|OPTIONS|TRACE) /[a-zA-Z0-9._~{}/-]*)?")))
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "Unsupported environment question");
        var projection = refresh.current(key).filter(p -> p.revision().equals(revision))
                .orElseThrow(EnvironmentQuery::changed);
        var page = answer(projection, service, question);
        if (page.nextCursor() != null) throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT);
        UUID session = sessionId == null ? UUID.randomUUID() : sessionId;
        UUID turn = UUID.randomUUID();
        if (!store.saveTurn(turn, session, key, revision, service, question, sessionId != null)) throw changed();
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
        return new Turn(saved.sessionId(), id, answer(historical, saved.serviceId(), saved.question()));
    }

    private Page answer(EnvironmentProjection projection, UUID service, String question) {
        return question.startsWith("HTTP_CALLERS")
                ? page(projection, null, null, 200, question.substring("HTTP_CALLERS".length()).strip(), "service:" + service)
                : page(projection, service, null, 200, "", "");
    }

    private static ResponseStatusException changed() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "Refresh the selected environment revision");
    }
}
