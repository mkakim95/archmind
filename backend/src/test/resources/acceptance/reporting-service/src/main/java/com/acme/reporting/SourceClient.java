package com.acme.reporting;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

@FeignClient(name = "source-service", path = "/api/resources")
interface SourceClient {

    @GetMapping("/{id}")
    ResourceView find(@PathVariable String id);
}

record ResourceView(String id, String referenceId, String status) {}
