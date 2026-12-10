package com.acme.source;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/revised-resources")
class ResourceController {

    @PostMapping
    ResourceResponse create(@RequestBody CreateResourceRequest request) {
        return new ResourceResponse("resource-1", request.referenceId(), "ACTIVE");
    }

    @GetMapping("/{id}")
    ResourceResponse find(@PathVariable String id) {
        return new ResourceResponse(id, "reference-1", "ACTIVE");
    }
}

record CreateResourceRequest(String referenceId) {}

record ResourceResponse(String id, String referenceId, String status) {}
