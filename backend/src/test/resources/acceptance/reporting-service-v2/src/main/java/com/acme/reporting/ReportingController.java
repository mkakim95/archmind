package com.acme.reporting;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/reports")
class ReportingController {

    @GetMapping("/{id}")
    ReportView find(@PathVariable String id) {
        return new ReportView(id, "current-projection-summary");
    }
}

record ReportView(String id, String summary) {}
