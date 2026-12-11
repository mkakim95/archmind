package kz.kazdream.archmind.analysis.asyncapi;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import kz.kazdream.archmind.analysis.asyncapi.AsyncApiDocument.Value;

/** Extracts declared application operations from AsyncAPI documents in one immutable repository snapshot. */
public final class AsyncApiParser {
    public record Location(String path, int startLine, int endLine) {}
    public record Fact(String contractPath, String operationId, String direction, String channelId,
                       String channelAddress, String messageId, String messageName, boolean reply, List<Location> locations) {}

    private final Map<String, Value> documents = new TreeMap<>();

    public void add(String path, String content) {
        if (path == null || !path.matches("(?i).+\\.(?:ya?ml|json)") || !repositoryPath(path)) {
            return;
        }
        Value root = AsyncApiDocument.parse(path, content);
        if (root != null) {
            documents.put(path, root);
        } else {
            documents.remove(path);
        }
    }

    public boolean hasContracts() {
        return documents.values().stream().anyMatch(doc -> majorVersion(doc) != 0);
    }

    /** Includes recognized roots whose current snapshot produces no facts. */
    public Set<String> contractPaths() {
        return documents.entrySet().stream()
                .filter(entry -> majorVersion(entry.getValue()) != 0)
                .map(Map.Entry::getKey)
                .collect(Collectors.toUnmodifiableSet());
    }

    private static int majorVersion(Value root) {
        String version = root.text("asyncapi");
        if (version != null && version.matches("2\\.6\\.[0-9]+")) {
            return 2;
        }
        return version != null && version.matches("3\\.[0-9]+\\.[0-9]+") ? 3 : 0;
    }

    public List<Fact> facts() {
        List<Fact> facts = new ArrayList<>();
        documents.forEach((path, doc) -> {
            int version = majorVersion(doc);
            if (version != 0) {
                facts.addAll(new AsyncApiExtraction(documents).extract(path, doc, version));
            }
        });
        return List.copyOf(facts);
    }

    static boolean repositoryPath(String path) {
        try {
            Path candidate = Path.of(path);
            return !path.isBlank() && !path.contains("\\") && !candidate.isAbsolute()
                    && !candidate.startsWith("..") && path.equals(candidate.normalize().toString());
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

}
