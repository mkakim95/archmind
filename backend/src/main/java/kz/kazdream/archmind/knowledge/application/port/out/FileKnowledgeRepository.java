package kz.kazdream.archmind.knowledge.application.port.out;

import java.time.Instant;
import java.util.UUID;

/**
 * Source-aware lifecycle boundary. Retirement removes a file from current
 * knowledge while retaining provenance needed to audit prior answers.
 */
public interface FileKnowledgeRepository {

    void retireFileKnowledge(UUID indexedFileId, Instant retiredAt);
}
