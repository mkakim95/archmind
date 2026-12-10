package kz.kazdream.archmind.linking.domain;

import java.util.Objects;

/** An empty value is authoritative only when {@link #availability()} is READY. */
public record ProjectionReadResult<T>(ProjectionAvailability availability, T value) {

    public ProjectionReadResult {
        Objects.requireNonNull(availability, "availability");
        Objects.requireNonNull(value, "value");
    }
}
