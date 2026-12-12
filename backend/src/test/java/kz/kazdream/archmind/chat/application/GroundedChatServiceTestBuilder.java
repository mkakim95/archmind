package kz.kazdream.archmind.chat.application;

import static org.mockito.Mockito.mock;

import java.time.Clock;
import java.util.List;
import java.util.Optional;
import kz.kazdream.archmind.chat.ChatProperties;
import kz.kazdream.archmind.chat.application.port.out.ChatPublicationLookup;
import kz.kazdream.archmind.chat.application.port.out.RefusalContextLookup;
import kz.kazdream.archmind.chat.application.port.out.ChatHistoryStore;
import kz.kazdream.archmind.chat.application.port.out.GroundedChatModelPort;
import kz.kazdream.archmind.diagram.application.port.in.VerifiedDiagramUseCase;
import kz.kazdream.archmind.retrieval.application.port.in.HybridRetrievalUseCase;
import kz.kazdream.archmind.servicecatalog.application.port.in.CatalogLookup;
import kz.kazdream.archmind.source.application.port.in.SourceLinkPort;

final class GroundedChatServiceTestBuilder {

    private final HybridRetrievalUseCase retrieval;
    private final CatalogLookup catalog;
    private final ChatHistoryStore history;
    private final GroundedChatModelPort model;
    private final SourceLinkPort sourceLinks;
    private final ChatProperties properties;
    private VerifiedDiagramUseCase diagrams = command -> Optional.empty();
    private RefusalContextLookup refusalContext = mock(RefusalContextLookup.class);
    private ChatPublicationLookup publications = ids -> List.of();
    private Clock clock = Clock.systemUTC();

    GroundedChatServiceTestBuilder(
            HybridRetrievalUseCase retrieval,
            CatalogLookup catalog,
            ChatHistoryStore history,
            GroundedChatModelPort model,
            SourceLinkPort sourceLinks,
            ChatProperties properties) {
        this.retrieval = retrieval;
        this.catalog = catalog;
        this.history = history;
        this.model = model;
        this.sourceLinks = sourceLinks;
        this.properties = properties;
    }

    GroundedChatServiceTestBuilder withDiagrams(VerifiedDiagramUseCase diagrams) {
        this.diagrams = diagrams;
        return this;
    }

    GroundedChatServiceTestBuilder withClock(Clock clock) {
        this.clock = clock;
        return this;
    }

    GroundedChatServiceTestBuilder withRefusalContext(RefusalContextLookup refusalContext) {
        this.refusalContext = refusalContext;
        return this;
    }

    GroundedChatServiceTestBuilder withPublications(ChatPublicationLookup publications) {
        this.publications = publications;
        return this;
    }

    GroundedChatService build() {
        return new GroundedChatService(
                retrieval,
                catalog,
                history,
                diagrams,
                sourceLinks,
                properties,
                new GroundingContextAssembler(properties),
                new GroundedAnswerComposer(model),
                refusalContext,
                clock,
                publications);
    }
}
