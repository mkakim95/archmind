package kz.kazdream.archmind.servicecatalog.infrastructure.web;

import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import kz.kazdream.archmind.servicecatalog.application.ServiceGroupView;
import kz.kazdream.archmind.servicecatalog.application.port.in.ServiceGroupUseCase;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/service-groups")
public class ServiceGroupController {

    private final ServiceGroupUseCase groups;

    public ServiceGroupController(ServiceGroupUseCase groups) {
        this.groups = groups;
    }

    @GetMapping
    public List<ServiceGroupView> list() {
        return groups.list();
    }

    @PostMapping
    public ResponseEntity<ServiceGroupView> create(@Valid @RequestBody SaveGroupRequest request) {
        ServiceGroupView created = groups.create(request.toCommand());
        return ResponseEntity.created(URI.create("/api/service-groups/" + created.id())).body(created);
    }

    @PutMapping("/{groupId}")
    public ServiceGroupView update(
            @PathVariable UUID groupId, @Valid @RequestBody SaveGroupRequest request) {
        return groups.update(groupId, request.toCommand());
    }

    @DeleteMapping("/{groupId}")
    public ResponseEntity<Void> delete(@PathVariable UUID groupId) {
        groups.delete(groupId);
        return ResponseEntity.noContent().build();
    }
}
