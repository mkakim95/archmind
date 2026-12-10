package kz.kazdream.archmind.source.application.port.in;

import kz.kazdream.archmind.source.domain.SourceChangeEvent;
import kz.kazdream.archmind.source.domain.SourceChangeSet;

/** Commit-pinned source material consumed by incremental indexing. */
public interface SourceChangeDataPort {

    SourceChangeSet load(SourceChangeEvent event);
}
