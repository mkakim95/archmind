package kz.kazdream.archmind.impact.infrastructure.web;

import java.util.List;
import java.util.UUID;
import kz.kazdream.archmind.impact.application.ImpactAnalysis;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/impact")
public class ImpactController {
    private final ImpactAnalysis analysis;

    public ImpactController(ImpactAnalysis analysis) {
        this.analysis = analysis;
    }

    @GetMapping("/resolve")
    public ImpactAnalysis.Resolution resolve(@RequestParam UUID serviceId, @RequestParam List<UUID> factId) {
        return analysis.resolve(serviceId, factId);
    }

    @GetMapping("/resources/{resourceId}")
    public ImpactAnalysis.Result analyze(@PathVariable UUID resourceId, @RequestParam(required = false) String cursor,
                                         @RequestParam(defaultValue = "50") int limit) {
        return analysis.analyze(resourceId, cursor, limit);
    }

    @GetMapping("/resources/{resourceId}/services/{serviceId}/paths")
    public ImpactAnalysis.Paths paths(@PathVariable UUID resourceId, @PathVariable UUID serviceId,
                                      @RequestParam String revision, @RequestParam(required = false) String cursor,
                                      @RequestParam(defaultValue = "10") int limit) {
        return analysis.paths(resourceId, serviceId, revision, cursor, limit);
    }
}
