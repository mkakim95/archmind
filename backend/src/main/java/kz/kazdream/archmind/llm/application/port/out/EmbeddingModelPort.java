package kz.kazdream.archmind.llm.application.port.out;

import java.util.List;

public interface EmbeddingModelPort {

    List<float[]> embed(List<String> texts);
}

