package kz.kazdream.archmind.environment.infrastructure.web;

import java.util.List;
import java.util.UUID;
import kz.kazdream.archmind.environment.application.EnvironmentQuery;
import kz.kazdream.archmind.environment.application.EnvironmentQuery.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/environments")
public class EnvironmentController {
    private final EnvironmentQuery query;

    public EnvironmentController(EnvironmentQuery query) { this.query = query; }

    @GetMapping
    public List<Option> list() { return query.list(); }

    @GetMapping({"/{key}/graph", "/{key}/services/{id}/dependencies"})
    public Page graph(@PathVariable String key, @PathVariable(required = false) UUID id,
                      @RequestParam String revision, @RequestParam(required = false) String cursor,
                      @RequestParam(defaultValue = "50") int limit, @RequestParam(defaultValue = "") String q,
                      @RequestParam(defaultValue = "") String destination) {
        return query.graph(key, revision, id, cursor, limit, q, destination);
    }

    public record Question(String revision, UUID serviceId, String question, UUID sessionId) {}

    @PostMapping("/{key}/chat")
    public Turn ask(@PathVariable String key, @RequestBody Question body) {
        return query.ask(key, body.revision(), body.serviceId(), body.question(), body.sessionId());
    }

    @GetMapping("/{key}/turns/{id}")
    public Turn turn(@PathVariable String key, @PathVariable UUID id, @RequestParam String revision) {
        return query.turn(key, revision, id);
    }
}
