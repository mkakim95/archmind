package kz.kazdream.archmind.chat.domain;

import java.util.List;
import kz.kazdream.archmind.diagram.domain.VerifiedDiagram;

/** Structured answer material stored together with the plain text transcript. */
public record ChatAnswerDetails(List<CitedPassage> passages, VerifiedDiagram diagram, RefusalDiagnostics diagnostics) {
    public ChatAnswerDetails {
        passages = List.copyOf(passages);
    }
}
