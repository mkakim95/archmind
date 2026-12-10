package kz.kazdream.archmind.retrieval.infrastructure.persistence;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Translates a natural language question into a {@code websearch_to_tsquery} expression shared by
 * every lexical retrieval strategy.
 */
final class RetrievalSearchQuery {

    private static final Set<String> STOP_WORDS = Set.of(
            "about", "does", "explain", "from", "have", "how", "into", "service", "services",
            "that", "the", "this", "what", "when", "where", "which", "who", "with");

    private static final int MAX_TERMS = 12;
    private static final int MIN_TERM_LENGTH = 3;

    private RetrievalSearchQuery() {}

    static String of(String query) {
        List<String> terms = new ArrayList<>();
        for (String token : query.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}_./:-]+")) {
            String cleaned = token.replace("\"", "").strip();
            if (cleaned.length() >= MIN_TERM_LENGTH && !STOP_WORDS.contains(cleaned)) {
                terms.add(cleaned);
            }
        }
        if (terms.isEmpty()) {
            return query;
        }
        return String.join(" OR ", terms.stream().distinct().limit(MAX_TERMS).toList());
    }
}
