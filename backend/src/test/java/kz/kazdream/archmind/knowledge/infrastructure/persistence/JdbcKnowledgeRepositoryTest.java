package kz.kazdream.archmind.knowledge.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import kz.kazdream.archmind.knowledge.application.port.out.KnowledgeWriteOperations;
import kz.kazdream.archmind.knowledge.application.port.out.SavedNodeObservation;
import kz.kazdream.archmind.knowledge.domain.ArchitectureNode;
import kz.kazdream.archmind.knowledge.domain.Evidence;
import kz.kazdream.archmind.knowledge.domain.NodeType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.simple.JdbcClient;

@ExtendWith(MockitoExtension.class)
class JdbcKnowledgeRepositoryTest {

    private static final Instant NOW = Instant.parse("2026-07-29T12:00:00Z");

    @Mock
    JdbcClient jdbc;

    @Mock
    KnowledgeWriteOperations writer;

    JdbcKnowledgeRepository repository;

    @BeforeEach
    void setUp() {
        repository = new JdbcKnowledgeRepository(jdbc, writer);
    }

    @Test
    void writesNodeEvidenceAndLinkInTheExistingOrder() {
        UUID serviceId = UUID.randomUUID();
        ArchitectureNode observation = node(UUID.randomUUID(), serviceId);
        ArchitectureNode savedNode = node(UUID.randomUUID(), serviceId);
        Evidence evidence = evidence(UUID.randomUUID(), serviceId);
        Evidence savedEvidence = evidence(UUID.randomUUID(), serviceId);
        when(writer.upsertNode(observation)).thenReturn(savedNode);
        when(writer.upsertEvidence(evidence)).thenReturn(savedEvidence);

        SavedNodeObservation saved =
                repository.upsertNodeWithEvidence(observation, evidence);

        assertThat(saved).isEqualTo(new SavedNodeObservation(savedNode, savedEvidence));
        InOrder order = inOrder(writer);
        order.verify(writer).upsertNode(observation);
        order.verify(writer).upsertEvidence(evidence);
        order.verify(writer).attachNodeEvidence(
                serviceId,
                savedNode.id(),
                savedEvidence.id(),
                observation.attributesJson());
        order.verifyNoMoreInteractions();
    }

    @Test
    void rejectsCrossServiceObservationBeforeStartingWrites() {
        ArchitectureNode observation = node(UUID.randomUUID(), UUID.randomUUID());
        Evidence evidence = evidence(UUID.randomUUID(), UUID.randomUUID());

        assertThatThrownBy(() -> repository.upsertNodeWithEvidence(observation, evidence))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("node observation and evidence must belong to the same service");

        verifyNoInteractions(writer);
    }

    @Test
    void keepsTheJdbcWriterPackagePrivate() {
        assertThat(Modifier.isPublic(JdbcKnowledgeWriter.class.getModifiers())).isFalse();
    }

    private static ArchitectureNode node(UUID id, UUID serviceId) {
        return new ArchitectureNode(
                id,
                serviceId,
                NodeType.CODE_SYMBOL,
                "source.Resource",
                "Resource",
                "{\"kind\":\"CLASS\"}",
                NOW,
                NOW);
    }

    private static Evidence evidence(UUID id, UUID serviceId) {
        return new Evidence(
                id,
                serviceId,
                UUID.randomUUID(),
                UUID.randomUUID(),
                "src/main/java/Resource.java",
                1,
                3,
                "a".repeat(40),
                "test-analyzer",
                "1.0.0",
                new BigDecimal("0.9500"),
                "b".repeat(64),
                null,
                NOW);
    }
}
