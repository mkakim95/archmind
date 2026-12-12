package kz.kazdream.archmind.operations.infrastructure.web;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.Clock;
import kz.kazdream.archmind.operations.application.OperationsQuery;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class OperationsController {
    private final OperationsQuery operations;
    private final Clock clock;

    public OperationsController(OperationsQuery operations, Clock clock) {
        this.operations = operations;
        this.clock = clock;
    }

    @GetMapping("/api/operations/services")
    public OperationsQuery.Page services(
            @RequestParam(defaultValue = "0") @Min(0) int offset,
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int limit) {
        return operations.read(offset, limit, clock.instant());
    }
}
