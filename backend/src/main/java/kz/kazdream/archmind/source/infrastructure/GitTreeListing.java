package kz.kazdream.archmind.source.infrastructure;

import static kz.kazdream.archmind.source.infrastructure.SourceProviderHttpExchange.malformed;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/** Validates Git tree entries across all pages, counting directories and submodules in provider totals. */
public final class GitTreeListing {

    private final Set<String> seen = new HashSet<>();
    private final List<String> blobs = new ArrayList<>();

    public void addPage(JsonNode entries) {
        if (!entries.isArray()) {
            throw malformed("Repository tree response is not an array", null);
        }
        for (JsonNode entry : entries) {
            JsonNode name = entry.path("path");
            if (!name.isTextual() || name.asText().isBlank() || !seen.add(name.asText())) {
                throw malformed("Repository tree entry has no unique path", null);
            }
            switch (entry.path("type").asText("")) {
                case "blob" -> blobs.add(name.asText());
                case "tree", "commit" -> { /* directories and submodules */ }
                default -> throw malformed("Repository tree entry has an unknown type", null);
            }
        }
    }

    public int count() {
        return seen.size();
    }

    public List<String> paths() {
        return List.copyOf(blobs);
    }
}
