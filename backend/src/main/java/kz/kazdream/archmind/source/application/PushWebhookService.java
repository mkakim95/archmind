package kz.kazdream.archmind.source.application;

import java.time.Clock;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import kz.kazdream.archmind.source.application.port.in.PushWebhookUseCase;
import kz.kazdream.archmind.source.application.port.out.ActiveSourceRepositoryLookup;
import kz.kazdream.archmind.source.application.port.out.ActiveSourceRepositoryLookup.ActiveSourceRepository;
import kz.kazdream.archmind.source.application.port.out.PushEventParser;
import kz.kazdream.archmind.source.application.port.out.PushEventParser.ParsedPushEvent;
import kz.kazdream.archmind.source.application.port.out.SourceChangeEventSink;
import kz.kazdream.archmind.source.domain.RepositoryCoordinates;
import kz.kazdream.archmind.source.domain.SourceChangeEvent;
import kz.kazdream.archmind.source.domain.SourceDeliveryContext;
import kz.kazdream.archmind.source.domain.SourceProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class PushWebhookService implements PushWebhookUseCase {

    private static final Logger LOGGER = LoggerFactory.getLogger(PushWebhookService.class);

    private final Map<SourceProvider, PushEventParser> parsers = new EnumMap<>(SourceProvider.class);
    private final ActiveSourceRepositoryLookup repositories;
    private final SourceChangeEventSink eventSink;
    private final Clock clock;

    @Autowired
    public PushWebhookService(
            List<PushEventParser> parsers,
            ActiveSourceRepositoryLookup repositories,
            SourceChangeEventSink eventSink) {
        this(parsers, repositories, eventSink, Clock.systemUTC());
    }

    PushWebhookService(
            List<PushEventParser> parsers,
            ActiveSourceRepositoryLookup repositories,
            SourceChangeEventSink eventSink,
            Clock clock) {
        for (PushEventParser parser : parsers) {
            PushEventParser previous = this.parsers.put(parser.provider(), parser);
            if (previous != null) {
                throw new IllegalStateException(
                        "more than one push event parser is configured for " + parser.provider());
            }
        }
        this.repositories = repositories;
        this.eventSink = eventSink;
        this.clock = clock;
    }

    @Override
    public PushWebhookResult receive(
            SourceProvider provider,
            String eventType,
            SourceDeliveryContext delivery,
            String payload) {
        PushEventParser parser = parsers.get(provider);
        if (parser == null) {
            throw new PushWebhookException(
                    "PROVIDER_NOT_CONFIGURED",
                    provider.displayName() + " push ingestion is not configured");
        }
        Optional<ParsedPushEvent> parsed = parser.parse(eventType, payload);
        if (parsed.isEmpty()) {
            LOGGER.info("Ignoring {} delivery without indexable branch changes", provider.displayName());
            return PushWebhookResult.ignored("NO_INDEXABLE_CHANGE");
        }
        ParsedPushEvent push = parsed.get();

        Optional<ActiveSourceRepository> registration;
        try {
            registration = repositories.findActiveRepository(provider, push.projectId(), push.branch());
        } catch (IllegalArgumentException exception) {
            throw new PushWebhookException(
                    "MALFORMED_PUSH_EVENT", "Push event contains an invalid branch ref", exception);
        }
        if (registration.isEmpty()) {
            LOGGER.info(
                    "Ignoring {} push project={} branch={}: no active indexed catalog match",
                    provider.displayName(),
                    push.projectId(),
                    push.branch());
            return PushWebhookResult.ignored("NO_ACTIVE_INDEXED_CATALOG_MATCH");
        }

        ActiveSourceRepository active = registration.get();
        RepositoryCoordinates repository = new RepositoryCoordinates(
                provider, push.projectId(), active.repositoryUrl());
        try {
            String identity = SourceChangeEvent.identity(repository, push.branch(), push.afterSha());
            SourceChangeEvent event = new SourceChangeEvent(
                    active.serviceId(),
                    repository,
                    push.branch(),
                    push.beforeSha(),
                    push.afterSha(),
                    identity,
                    delivery,
                    clock.instant(),
                    push.forced());
            eventSink.accept(event);
            LOGGER.info(
                    "Accepted {} push project={} branch={} before={} after={}",
                    provider.displayName(),
                    push.projectId(),
                    event.branch(),
                    event.beforeSha(),
                    event.afterSha());
            return PushWebhookResult.accepted(identity);
        } catch (IllegalArgumentException exception) {
            throw new PushWebhookException(
                    "MALFORMED_PUSH_EVENT", "Push event contains an invalid commit identity", exception);
        }
    }
}
