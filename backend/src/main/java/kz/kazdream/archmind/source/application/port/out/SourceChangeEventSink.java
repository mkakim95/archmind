package kz.kazdream.archmind.source.application.port.out;

import kz.kazdream.archmind.source.domain.SourceChangeEvent;

/** In-process handoff to idempotent incremental-index scheduling. */
@FunctionalInterface
public interface SourceChangeEventSink {

    void accept(SourceChangeEvent event);
}
