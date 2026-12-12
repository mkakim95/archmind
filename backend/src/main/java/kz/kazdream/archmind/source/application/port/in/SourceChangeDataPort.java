package kz.kazdream.archmind.source.application.port.in;

import kz.kazdream.archmind.source.domain.SourceChangeEvent;
import kz.kazdream.archmind.source.domain.SourceChangeSet;

/** Commit-pinned metadata. Check completeness and apply the path policy before reading content. */
public interface SourceChangeDataPort {

    SourceChangeSet load(SourceChangeEvent event);
}
