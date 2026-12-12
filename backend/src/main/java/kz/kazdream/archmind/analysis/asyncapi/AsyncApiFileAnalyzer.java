package kz.kazdream.archmind.analysis.asyncapi;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.analysis.asyncapi.AsyncApiParser.Fact;
import kz.kazdream.archmind.analysis.asyncapi.AsyncApiParser.Location;
import kz.kazdream.archmind.analysis.support.AnalysisEvidence;
import kz.kazdream.archmind.analysis.support.AnalysisJson;
import kz.kazdream.archmind.analysis.support.AnalysisKeys;
import kz.kazdream.archmind.indexing.application.port.out.FileAnalyzer;
import kz.kazdream.archmind.indexing.application.port.out.RepositoryContextCollector;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedNode;
import kz.kazdream.archmind.indexing.domain.analysis.ContentDigest;
import kz.kazdream.archmind.indexing.domain.analysis.FileAnalysisResult;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext.SnapshotFile;
import kz.kazdream.archmind.knowledge.domain.NodeType;
import org.springframework.stereotype.Component;

/** Assigns each observation to the physical file and range that supports the operation. */
@Component
public final class AsyncApiFileAnalyzer implements FileAnalyzer {

    private static final String NAME = "asyncapi";
    private static final String VERSION = "1.0.0";

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public String version() {
        return VERSION;
    }

    @Override
    public boolean supports(IndexingFileInput file) {
        if (file.isBinary() || !documentPath(file.path())) {
            return false;
        }
        var parser = new AsyncApiParser();
        parser.add(file.path(), file.content());
        return parser.hasContracts();
    }

    @Override
    public boolean supports(IndexingFileInput file, RepositoryAnalysisContext context) {
        return context.snapshotNodes(file).stream()
                .anyMatch(node -> NAME.equals(node.evidence().analyzerName()));
    }

    @Override
    public FileAnalysisResult analyze(IndexingFileInput file) {
        RepositoryContextCollector collector = contextCollector();
        if (!file.isBinary() && collector.accepts(file.path())) {
            collector.add(file);
        }
        return analyze(file, collector.build());
    }

    @Override
    public FileAnalysisResult analyze(IndexingFileInput file, RepositoryAnalysisContext context) {
        var nodes = context.snapshotNodes(file).stream()
                .filter(node -> NAME.equals(node.evidence().analyzerName())).toList();
        return new FileAnalysisResult(nodes, List.of(), List.of());
    }

    private static boolean documentPath(String path) {
        String normalized = path.toLowerCase(Locale.ROOT);
        return normalized.endsWith(".yaml") || normalized.endsWith(".yml") || normalized.endsWith(".json");
    }

    @Override
    public RepositoryContextCollector contextCollector() {
        return new Collector();
    }

    private static final class Collector implements RepositoryContextCollector {
        private final AsyncApiParser parser = new AsyncApiParser();
        private UUID repositoryId;
        private String commitSha;

        @Override
        public boolean supportsIncremental() {
            return true;
        }

        @Override
        public boolean accepts(String path) {
            return documentPath(path);
        }

        @Override
        public boolean acceptsCompanion(String path) {
            return documentPath(path);
        }

        @Override
        public boolean hasSnapshotRoots() {
            return parser.hasContracts();
        }

        @Override
        public void add(IndexingFileInput file) {
            if (repositoryId != null && (!repositoryId.equals(file.repositoryId()) || !commitSha.equals(file.commitSha()))) {
                throw new IllegalArgumentException("contract files must belong to one repository snapshot");
            }
            repositoryId = file.repositoryId();
            commitSha = file.commitSha();
            parser.add(file.path(), file.content());
        }

        @Override
        public RepositoryAnalysisContext build() {
            // Distinct declarations may have identical labels. Their shared node needs every
            // distinct physical observation and one consistent expected evidence count.
            Map<Operation, Set<Location>> operations = new LinkedHashMap<>();
            for (Fact fact : parser.facts()) {
                operations.computeIfAbsent(new Operation(fact), ignored -> new LinkedHashSet<>())
                        .addAll(fact.locations());
            }
            Map<SnapshotFile, List<AnalyzedNode>> nodes = new LinkedHashMap<>();
            // A recognized root still depends on its companions when a resolution limit leaves
            // it without facts. Preserve its input marker so a later companion change can recover it.
            parser.contractPaths().forEach(path ->
                    nodes.put(new SnapshotFile(repositoryId, commitSha, path), new ArrayList<>()));
            if (nodes.isEmpty()) {
                return RepositoryAnalysisContext.empty();
            }
            operations.forEach((operation, locations) -> operation.emit(repositoryId, commitSha, locations, nodes));
            return new RepositoryAnalysisContext(Map.of(), Map.of(), Map.of(), nodes);
        }
    }

    private record Operation(String contractPath, String operationId, String direction, String channelId,
                             String channelAddress, String messageId, String messageName, boolean reply) {
        Operation(Fact fact) {
            this(fact.contractPath(), fact.operationId(), fact.direction(), fact.channelId(), fact.channelAddress(),
                    fact.messageId(), fact.messageName(), fact.reply());
        }

        void emit(UUID repositoryId, String commitSha, Set<Location> locations, Map<SnapshotFile, List<AnalyzedNode>> nodes) {
            Map<String, Object> attributes = new LinkedHashMap<>();
            attributes.put("contractFormat", "AsyncAPI");
            attributes.put("contractPath", contractPath);
            attributes.put("operationId", operationId);
            attributes.put("direction", direction);
            attributes.put("reply", reply);
            attributes.put("channelId", channelId);
            attributes.put("channelAddress", channelAddress);
            attributes.put("messageId", messageId);
            attributes.put("messageName", messageName);
            String stableKey = "message-operation:"
                    + ContentDigest.sha256(repositoryId + ":" + AnalysisJson.object(attributes));
            attributes.put("sourceCount", locations.size());
            String json = AnalysisJson.object(attributes);
            String label = AnalysisKeys.displayName(
                    operationId != null ? operationId : channelId != null ? channelId : contractPath);
            for (Location location : locations) {
                var evidence = AnalysisEvidence.forFile(NAME, VERSION, location.path(),
                        location.startLine(), location.endLine(), 1, stableKey);
                var node = new AnalyzedNode(NodeType.MESSAGE_OPERATION, stableKey, label, json, evidence);
                var file = new SnapshotFile(repositoryId, commitSha, location.path());
                nodes.computeIfAbsent(file, ignored -> new ArrayList<>()).add(node);
            }
        }
    }
}
