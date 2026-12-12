package kz.kazdream.archmind.indexing.infrastructure.web;

import java.util.List;
import java.util.UUID;
import kz.kazdream.archmind.indexing.application.IndexingJobLifecycle;
import kz.kazdream.archmind.indexing.domain.IndexingCancellation;
import kz.kazdream.archmind.llm.application.port.out.EmbeddingCoverageStore;
import kz.kazdream.archmind.servicecatalog.application.CatalogServiceReference;
import kz.kazdream.archmind.servicecatalog.application.port.in.CatalogLookup;
import kz.kazdream.archmind.servicecatalog.application.port.out.ManualFullReindexPort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/services/{serviceId}")
public class IndexingJobController {

    private final IndexingJobLifecycle jobs;
    private final CatalogLookup catalog;
    private final ManualFullReindexPort manualReindex;
    private final EmbeddingCoverageStore embeddings;

    public IndexingJobController(
            IndexingJobLifecycle jobs,
            CatalogLookup catalog,
            ManualFullReindexPort manualReindex,
            EmbeddingCoverageStore embeddings) {
        this.jobs = jobs;
        this.catalog = catalog;
        this.manualReindex = manualReindex;
        this.embeddings = embeddings;
    }

    @PostMapping("/reindex")
    public ResponseEntity<ManualFullReindexPort.ReindexReceipt> reindex(
            @PathVariable UUID serviceId) {
        return ResponseEntity.accepted().body(manualReindex.request(requireActiveService(serviceId)));
    }

    public record EmbeddingRetryReceipt(int requeued) {}

    @PostMapping("/embeddings/retry")
    public EmbeddingRetryReceipt retryEmbeddings(@PathVariable UUID serviceId) {
        requireActiveService(serviceId);
        return new EmbeddingRetryReceipt(embeddings.requeueFailed(serviceId));
    }

    private CatalogServiceReference requireActiveService(UUID serviceId) {
        var service = catalog.findService(serviceId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "service not found"));
        if (!service.active()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "service is inactive");
        }
        return service;
    }

    @GetMapping("/indexing-jobs")
    public List<IndexingJobView> recent(
            @PathVariable UUID serviceId,
            @RequestParam(defaultValue = "20") int limit) {
        requireService(serviceId);
        if (limit < 1 || limit > 100) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "limit must be between 1 and 100");
        }
        return jobs.recent(serviceId, limit).stream().map(IndexingJobView::from).toList();
    }

    @GetMapping("/indexing-jobs/{jobId}")
    public IndexingJobView get(
            @PathVariable UUID serviceId,
            @PathVariable UUID jobId) {
        var job = jobs.find(jobId)
                .filter(value -> value.serviceId().equals(serviceId))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "indexing job not found"));
        return IndexingJobView.from(job);
    }

    /**
     * Asks a job to stop.
     *
     * <p>Finding the job already finished is reported as an outcome rather than an error: two
     * operators watching the same run, or a run that ended while the request was in flight, is
     * ordinary, and the caller needs the job's state either way.
     */
    @PostMapping("/indexing-jobs/{jobId}/cancel")
    public IndexingCancellationView cancel(
            @PathVariable UUID serviceId,
            @PathVariable UUID jobId) {
        requireService(serviceId);
        IndexingCancellation outcome;
        try {
            outcome = jobs.requestCancellation(serviceId, jobId);
        } catch (IllegalArgumentException notFound) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "indexing job not found");
        }
        var job = jobs.find(jobId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "indexing job not found"));
        return new IndexingCancellationView(jobId, outcome.name(), job.status().name());
    }

    private void requireService(UUID serviceId) {
        if (catalog.findService(serviceId).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "service not found");
        }
    }
}
