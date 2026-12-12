package kz.kazdream.archmind.retrieval.application;

import java.util.function.Supplier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** Keep candidate ranking, evidence hydration and projection queries on one published snapshot. */
@Component
public class RetrievalSnapshot {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public <T> T read(Supplier<T> queries) {
        return queries.get();
    }
}
