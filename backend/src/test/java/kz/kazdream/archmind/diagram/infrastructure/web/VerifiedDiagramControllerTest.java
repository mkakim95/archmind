package kz.kazdream.archmind.diagram.infrastructure.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import kz.kazdream.archmind.diagram.application.DiagramCommand;
import kz.kazdream.archmind.diagram.application.DiagramRequestException;
import kz.kazdream.archmind.diagram.application.port.in.LandscapeDiagramUseCase;
import kz.kazdream.archmind.diagram.application.port.in.VerifiedDiagramUseCase;
import kz.kazdream.archmind.diagram.domain.DiagramEdge;
import kz.kazdream.archmind.diagram.domain.DiagramLink;
import kz.kazdream.archmind.diagram.domain.DiagramNode;
import kz.kazdream.archmind.diagram.domain.DiagramType;
import kz.kazdream.archmind.diagram.domain.VerifiedDiagram;
import kz.kazdream.archmind.knowledge.domain.NodeType;
import kz.kazdream.archmind.knowledge.domain.RelationType;
import kz.kazdream.archmind.web.ApiExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class VerifiedDiagramControllerTest {

    private static final UUID SERVICE_ID = UUID.randomUUID();
    private VerifiedDiagramUseCase diagrams;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        diagrams = mock(VerifiedDiagramUseCase.class);
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        mvc = MockMvcBuilders.standaloneSetup(new VerifiedDiagramController(diagrams, mock(LandscapeDiagramUseCase.class)))
                .setControllerAdvice(new DiagramApiExceptionHandler(), new ApiExceptionHandler())
                .setValidator(validator)
                .build();
    }

    @Test
    void landscapeAcceptsAnOverviewAndRejectsFocusOutsideItsScope() throws Exception {
        mvc.perform(post("/api/diagrams/landscape")
                        .contentType("application/json")
                        .content("""
                                {"type":"COMBINED","serviceIds":["%s"]}
                                """.formatted(SERVICE_ID)))
                .andExpect(status().isNoContent());

        mvc.perform(post("/api/diagrams/landscape")
                        .contentType("application/json")
                        .content("""
                                {"type":"REST","serviceIds":["%s"],"focusServiceId":"%s","depth":1}
                                """.formatted(SERVICE_ID, UUID.randomUUID())))
                .andExpect(status().isBadRequest());
    }

    @Test
    void returnsVerifiedMermaidAndSelectionMetadata() throws Exception {
        String edgeId = "relation:" + UUID.randomUUID();
        String linkId = "link:" + UUID.randomUUID();
        String tableNodeId = "node:" + UUID.randomUUID();
        when(diagrams.generate(any())).thenReturn(Optional.of(new VerifiedDiagram(
                DiagramType.KAFKA,
                "flowchart LR\n",
                List.of(new DiagramNode(
                        tableNodeId,
                        SERVICE_ID,
                        NodeType.DATABASE_TABLE,
                        "app.resource",
                        Map.of("definition", Map.of(
                                "source", "SQL_DDL",
                                "columns", List.of(Map.of(
                                        "name", "id",
                                        "databaseType", "BIGINT")))),
                        List.of(UUID.randomUUID()))),
                List.of(new DiagramEdge(
                        edgeId,
                        SERVICE_ID,
                        "node:" + UUID.randomUUID(),
                        "node:" + UUID.randomUUID(),
                        RelationType.PRODUCES_EVENT,
                        List.of(UUID.randomUUID()))),
                List.of(new DiagramLink(
                        linkId,
                        "node:" + UUID.randomUUID(),
                        "node:" + UUID.randomUUID(),
                        List.of(edgeId),
                        List.of(RelationType.PRODUCES_EVENT.name()))),
                List.of(),
                false)));

        mvc.perform(post("/api/diagrams")
                        .contentType("application/json")
                        .content("""
                                {
                                  "question": "Show the Kafka flow",
                                  "serviceIds": ["%s"],
                                  "type": "AUTO",
                                  "selectedEdgeIds": ["%s"]
                                }
                                """.formatted(SERVICE_ID, edgeId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("KAFKA"))
                .andExpect(jsonPath("$.mermaid").value("flowchart LR\n"))
                .andExpect(jsonPath("$.nodes[0].attributes.definition.source").value("SQL_DDL"))
                .andExpect(jsonPath("$.nodes[0].attributes.definition.columns[0].databaseType")
                        .value("BIGINT"))
                .andExpect(jsonPath("$.edges[0].id").value(edgeId))
                .andExpect(jsonPath("$.links[0].id").value(linkId))
                .andExpect(jsonPath("$.links[0].edgeIds[0]").value(edgeId));

        ArgumentCaptor<DiagramCommand> command = ArgumentCaptor.forClass(DiagramCommand.class);
        verify(diagrams).generate(command.capture());
        org.assertj.core.api.Assertions.assertThat(command.getValue().selectedEdgeIds())
                .containsExactly(edgeId);
    }

    @Test
    void returnsNoContentInsteadOfAnEmptyOrInventedDiagram() throws Exception {
        when(diagrams.generate(any())).thenReturn(Optional.empty());

        mvc.perform(post("/api/diagrams")
                        .contentType("application/json")
                        .content("""
                                {"question":"unknown","serviceIds":["%s"]}
                                """.formatted(SERVICE_ID)))
                .andExpect(status().isNoContent());
    }

    @Test
    void rejectsUnknownModelSelectedIds() throws Exception {
        when(diagrams.generate(any())).thenThrow(new DiagramRequestException(
                "INVALID_DIAGRAM_SELECTION", "outside verified projection"));

        mvc.perform(post("/api/diagrams")
                        .contentType("application/json")
                        .content("""
                                {
                                  "question":"diagram",
                                  "serviceIds":["%s"],
                                  "selectedEdgeIds":["relation:malicious"]
                                }
                                """.formatted(SERVICE_ID)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_DIAGRAM_SELECTION"));
    }
}
