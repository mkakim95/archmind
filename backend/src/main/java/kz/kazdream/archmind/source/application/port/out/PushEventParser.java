package kz.kazdream.archmind.source.application.port.out;

import java.util.Optional;
import kz.kazdream.archmind.source.domain.SourceProvider;

/**
 * Provider-specific push payload parsing. Implementations validate the delivered
 * event type and extract only the neutral facts incremental indexing needs.
 */
public interface PushEventParser {

    SourceProvider provider();

    /**
     * Returns the indexable push, or an empty result when the delivery is valid
     * but carries nothing to index, such as a handshake or a branch deletion.
     *
     * @throws kz.kazdream.archmind.source.application.PushWebhookException when the delivery is not a usable push
     */
    Optional<ParsedPushEvent> parse(String eventType, String payload);

    record ParsedPushEvent(long projectId, String branch, String beforeSha, String afterSha, boolean forced) {}
}
