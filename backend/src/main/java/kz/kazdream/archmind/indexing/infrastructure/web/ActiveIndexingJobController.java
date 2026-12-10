package kz.kazdream.archmind.indexing.infrastructure.web;

import java.util.List;
import kz.kazdream.archmind.indexing.application.IndexingJobLifecycle;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The live state of every indexing run, in one read.
 *
 * <p>A page that watches indexing has to ask again every couple of seconds. Asking per service
 * makes that cost grow with the catalog, so the whole answer is served here instead: the response
 * is proportional to the number of runs in flight, which is small even for a large catalog.
 */
@RestController
@RequestMapping("/api/indexing-jobs")
public class ActiveIndexingJobController {

    private final IndexingJobLifecycle jobs;

    public ActiveIndexingJobController(IndexingJobLifecycle jobs) {
        this.jobs = jobs;
    }

    @GetMapping("/active")
    public List<IndexingJobView> active() {
        return jobs.active().stream().map(IndexingJobView::from).toList();
    }
}
