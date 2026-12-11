package kz.kazdream.archmind.chat.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.chat.application.port.in.GroundedChatUseCase;
import kz.kazdream.archmind.chat.domain.ChatAnswer;
import kz.kazdream.archmind.chat.domain.ChatAnswerStatus;
import kz.kazdream.archmind.chat.domain.ChatEvidence;
import kz.kazdream.archmind.indexing.application.IndexingJobLifecycle;
import kz.kazdream.archmind.indexing.application.SingleIndexingWorker;
import kz.kazdream.archmind.indexing.domain.IndexingJobRequest;
import kz.kazdream.archmind.indexing.domain.IndexingJobStatus;
import kz.kazdream.archmind.indexing.domain.IndexingJobType;
import kz.kazdream.archmind.indexing.domain.IndexingTrigger;
import kz.kazdream.archmind.llm.application.EmbeddingBatchWorker;
import kz.kazdream.archmind.llm.application.port.out.EmbeddingModelPort;
import kz.kazdream.archmind.servicecatalog.application.RegisterServiceCommand;
import kz.kazdream.archmind.servicecatalog.application.ServiceCatalogService;
import kz.kazdream.archmind.servicecatalog.application.port.out.SourceRepositoryValidationPort;
import kz.kazdream.archmind.source.application.SourceChangeDataService;
import kz.kazdream.archmind.source.domain.SourceChangeEvent;
import kz.kazdream.archmind.source.domain.SourceChangeSet;
import kz.kazdream.archmind.source.domain.SourceChangeType;
import kz.kazdream.archmind.source.domain.SourceChangedFileContent;
import kz.kazdream.archmind.source.domain.SourceCommit;
import kz.kazdream.archmind.source.domain.SourceFileChange;
import kz.kazdream.archmind.source.domain.SourceProvider;
import kz.kazdream.archmind.source.domain.SourceRepositorySnapshot;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

/** Run against a dedicated PostgreSQL/pgvector database, with provider and model I/O replaced. */
@SpringBootTest(properties = {
    "spring.datasource.url=${FACT_TEST_DB_URL}", "spring.datasource.username=${FACT_TEST_DB_USER}",
    "spring.datasource.password=${FACT_TEST_DB_PASSWORD}", "archmind.indexing.initial-delay=1h",
    "archmind.linking.initial-delay=1h", "archmind.ai.embedding.initial-delay=1h"
})
@Transactional
class AsyncApiChatIT {
    private static final String CONTRACT = "api/contract.yaml";
    private static final String MESSAGES = "shared/messages.json";
    private static final String FIRST = "1".repeat(40);
    private static final String SECOND = "2".repeat(40);
    private static final String THIRD = "3".repeat(40);

    @Autowired ServiceCatalogService catalog;
    @Autowired IndexingJobLifecycle jobs;
    @Autowired SingleIndexingWorker indexing;
    @Autowired EmbeddingBatchWorker embeddings;
    @Autowired GroundedChatUseCase chat;
    @MockitoBean SourceRepositoryValidationPort validation;
    @MockitoBean SourceChangeDataService source;
    @MockitoBean EmbeddingModelPort embeddingModel;

    private UUID service;

    @BeforeEach
    void registerService() {
        when(validation.validate(any())).thenReturn(
                SourceRepositoryValidationPort.RepositoryValidationResult.success("GitHub"));
        when(embeddingModel.embed(anyList())).thenAnswer(call -> {
            List<String> texts = call.getArgument(0);
            return texts.stream().map(text -> {
                float[] vector = new float[768];
                vector[0] = 1;
                return vector;
            }).toList();
        });
        service = catalog.register(new RegisterServiceCommand("consumer-service", "GITHUB",
                "https://github.com/example/consumer-service", 817L, "main", null, true)).id();
    }

    @ParameterizedTest
    @ValueSource(strings = {"2.6.0", "3.0.0", "3.1.0"})
    void answersFromAnImmutableContractAcrossIndexingRuns(String version) {
        String contract = contract(version);
        String message = "{\n  \"message\": {\n    \"name\": \"ResourceChanged\"\n  }\n}";
        String renamed = message.replace("ResourceChanged", "ResourceUpdated");
        snapshot(FIRST, Map.of(CONTRACT, contract, MESSAGES, message));
        index(service, null, FIRST);
        var original = ask(service);
        assertAnswer(original, FIRST, "ResourceChanged");
        var sent = chat.ask(new ChatCommand(null, "Which messages does the application send and on which channels?",
                Set.of(service), "en"));
        assertThat(sent.status()).isEqualTo(ChatAnswerStatus.ANSWERED);
        assertThat(sent.answer()).contains("ResourceRequested", "resource.requests").doesNotContain("ResourceChanged");
        assertThat(sent.evidence()).extracting(ChatEvidence::filePath).containsOnly(CONTRACT);

        snapshot(SECOND, Map.of(CONTRACT, contract, MESSAGES, renamed));
        change(SECOND, SourceChangeType.MODIFIED, renamed);
        index(service, FIRST, SECOND);
        var updated = ask(service);
        assertAnswer(updated, SECOND, "ResourceUpdated");
        assertThat(updated.answer()).doesNotContain("ResourceChanged");
        assertThat(chat.history(original.sessionId()).messages().getLast().evidence())
                .containsExactlyInAnyOrderElementsOf(original.evidence());

        snapshot(THIRD, Map.of(CONTRACT, contract));
        change(THIRD, SourceChangeType.DELETED, null);
        index(service, SECOND, THIRD);
        var partial = ask(service);
        assertThat(partial.answer()).doesNotContain("ResourceUpdated", "ResourceChanged");
        assertThat(partial.evidence()).noneMatch(e -> e.filePath().equals(MESSAGES));
    }

    @Test
    void keepsDeclarationsInSeparateContractsWhenOperationChannelAndMessageAreIdentical() {
        String firstPath = "one/contract.yaml";
        String secondPath = "two/contract.yaml";
        String standalone = contract("3.0.0").replace("$ref: '../shared/messages.json#/message'", "name: ResourceChanged");
        snapshot(FIRST, Map.of(firstPath, standalone, secondPath, standalone));
        index(service, null, FIRST);
        var answer = ask(service);
        assertThat(answer.passages()).hasSize(2);
        for (String path : List.of(firstPath, secondPath)) {
            var passage = answer.passages().stream().filter(item -> item.text().contains(path)).findFirst().orElseThrow();
            assertThat(answer.evidence().stream().filter(e -> passage.evidenceIds().contains(e.id())))
                    .extracting(ChatEvidence::filePath).isNotEmpty().containsOnly(path);
        }
    }

    private ChatAnswer ask(UUID service) {
        return chat.ask(new ChatCommand(null, "Какие сообщения приложение получает и по каким каналам?",
                Set.of(service), "ru"));
    }

    @Test
    void distinguishesReplyMessagesFromOtherDeclarationsOnTheSameChannel() {
        String contract = """
                asyncapi: 3.1.0
                info: {title: Resource API, version: 1.0.0}
                channels:
                  requests:
                    address: resources.request
                    messages:
                      request: {name: ResourceRequest}
                  responses:
                    address: resources.reply
                    messages:
                      result: {name: ResourceResult}
                      notice: {name: GeneralNotice}
                operations:
                  lookup:
                    action: send
                    channel: {$ref: '#/channels/requests'}
                    reply:
                      channel: {$ref: '#/channels/responses'}
                      messages:
                        - {$ref: '#/channels/responses/messages/result'}
                """;
        snapshot(FIRST, Map.of(CONTRACT, contract));
        index(service, null, FIRST);
        assertThat(ask(service).answer())
                .contains("ResourceResult", "resources.reply", "ответ на операцию lookup")
                .doesNotContain("GeneralNotice", "ResourceRequest");
        var exchanged = chat.ask(new ChatCommand(null, "What messages does the application send or receive?",
                Set.of(service), "en"));
        assertThat(exchanged.answer()).contains("ResourceRequest", "ResourceResult").doesNotContain("GeneralNotice");
        var inventory = chat.ask(new ChatCommand(null, "Which messages are declared in the AsyncAPI contract?",
                Set.of(service), "en"));
        assertThat(inventory.passages()).anySatisfy(p -> assertThat(p.text())
                .contains("GeneralNotice", "direction unconfirmed"));
    }

    private static void assertAnswer(ChatAnswer answer, String sha, String expectedName) {
        assertThat(answer.status()).isEqualTo(ChatAnswerStatus.ANSWERED);
        assertThat(answer.answer()).contains(expectedName, "resource.changed");
        assertThat(answer.evidence()).extracting(ChatEvidence::filePath)
                .containsOnly(CONTRACT, MESSAGES).contains(CONTRACT, MESSAGES);
        assertThat(answer.evidence()).allSatisfy(e -> {
            assertThat(e.commitSha()).isEqualTo(sha);
            assertThat(e.url()).contains("/blob/" + sha + "/" + e.filePath() + "#L" + e.startLine());
        });
        assertThat(answer.evidence()).anyMatch(e -> e.filePath().equals(MESSAGES)
                && e.startLine() <= 3 && e.endLine() >= 3);
    }

    private void snapshot(String sha, Map<String, String> files) {
        when(source.load(any(), eq(sha))).thenReturn(SourceRepositorySnapshot.streamed(
                new SourceCommit(sha, null, Instant.now()), List.copyOf(files.keySet()), files::get));
    }

    private void change(String sha, SourceChangeType type, String content) {
        var file = new SourceChangedFileContent(new SourceFileChange(type, MESSAGES, MESSAGES), content);
        when(source.load(any(SourceChangeEvent.class))).thenAnswer(call -> new SourceChangeSet(
                call.getArgument(0), new SourceCommit(sha, null, Instant.now()), List.of(file)));
    }

    private void index(UUID service, String before, String after) {
        var type = before == null ? IndexingJobType.FULL : IndexingJobType.INCREMENTAL;
        var id = jobs.accept(new IndexingJobRequest(service, SourceProvider.GITHUB, 817L, "main", before,
                after, type, IndexingTrigger.WEBHOOK, null, Instant.now())).job().id();
        assertThat(indexing.runOne()).isTrue();
        embeddings.processAvailableBatch();
        var job = jobs.find(id).orElseThrow();
        assertThat(job.failedFiles()).isZero();
        assertThat(job.status()).isEqualTo(IndexingJobStatus.COMPLETED);
    }

    private static String contract(String version) {
        String channels = version.equals("2.6.0") ? """
                channels:
                  resource.changed:
                    publish:
                      operationId: acceptResource
                      message:
                        $ref: '../shared/messages.json#/message'
                  resource.requests:
                    subscribe:
                      operationId: requestResource
                      message: {name: ResourceRequested}
                """ : """
                channels:
                  updates:
                    address: resource.changed
                    messages:
                      changed:
                        $ref: '../shared/messages.json#/message'
                  requests:
                    address: resource.requests
                    messages:
                      request: {name: ResourceRequested}
                operations:
                  acceptResource:
                    action: receive
                    channel:
                      $ref: '#/channels/updates'
                  requestResource:
                    action: send
                    channel:
                      $ref: '#/channels/requests'
                """;
        return "asyncapi: " + version + "\ninfo: {title: Resource API, version: 1.0.0}\n" + channels;
    }
}
