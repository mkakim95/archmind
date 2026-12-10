package com.acme.reporting;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/report-exports")
class ReportExportController {

    @GetMapping
    String export() {
        return "ready";
    }
}
