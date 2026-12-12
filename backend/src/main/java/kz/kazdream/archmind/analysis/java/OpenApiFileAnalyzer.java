package kz.kazdream.archmind.analysis.java;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import kz.kazdream.archmind.analysis.support.AnalysisJson;
import kz.kazdream.archmind.indexing.application.AnalyzerPipeline;
import kz.kazdream.archmind.indexing.application.port.out.FileAnalyzer;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedEvidence;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedNode;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedRelation;
import kz.kazdream.archmind.indexing.domain.analysis.FileAnalysisResult;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.indexing.domain.analysis.NodeReference;
import kz.kazdream.archmind.knowledge.domain.NodeType;
import kz.kazdream.archmind.knowledge.domain.RelationType;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/** Parses OpenAPI 3.x and Swagger 2.x endpoint declarations. */
@Component
public final class OpenApiFileAnalyzer implements FileAnalyzer {

    static final String ANALYZER_NAME = "openapi-rest";
    static final String VERSION = "1.0.0";
    private static final Set<String> HTTP_METHODS = Set.of(
            "get", "post", "put", "delete", "patch", "head", "options", "trace");

    private final Yaml yaml;

    public OpenApiFileAnalyzer() {
        LoaderOptions options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        options.setMaxAliasesForCollections(50);
        this.yaml = new Yaml(new SafeConstructor(options));
    }

    @Override
    public String name() {
        return ANALYZER_NAME;
    }

    @Override
    public String version() {
        return VERSION;
    }

    @Override
    public boolean supports(IndexingFileInput file) {
        String path = file.path().toLowerCase(Locale.ROOT);
        String filename = path.substring(path.lastIndexOf('/') + 1);
        boolean supportedExtension = filename.endsWith(".yaml")
                || filename.endsWith(".yml")
                || filename.endsWith(".json");
        if (!supportedExtension) {
            return false;
        }
        return filename.contains("openapi")
                || filename.contains("swagger")
                || file.content().lines()
                        .limit(50)
                        .map(String::stripLeading)
                        .anyMatch(line -> line.startsWith("openapi:")
                                || line.startsWith("swagger:")
                                || line.startsWith("\"openapi\"")
                                || line.startsWith("\"swagger\""));
    }

    @Override
    public FileAnalysisResult analyze(IndexingFileInput file) {
        Object loaded;
        try {
            loaded = yaml.load(file.content());
        } catch (RuntimeException malformedDocument) {
            // Parser diagnostics can include raw configuration excerpts.
            throw new IllegalArgumentException("Cannot parse API declaration");
        }
        if (!(loaded instanceof Map<?, ?> document)
                || !(document.containsKey("openapi") || document.containsKey("swagger"))
                || !(document.get("paths") instanceof Map<?, ?> paths)) {
            return FileAnalysisResult.empty();
        }
        List<AnalyzedNode> nodes = new ArrayList<>();
        List<AnalyzedRelation> relations = new ArrayList<>();
        Set<String> identities = new LinkedHashSet<>();
        for (Map.Entry<?, ?> pathEntry : paths.entrySet()) {
            if (!(pathEntry.getKey() instanceof String declaredPath)
                    || !(pathEntry.getValue() instanceof Map<?, ?> pathItem)) {
                continue;
            }
            for (Map.Entry<?, ?> operationEntry : pathItem.entrySet()) {
                if (!(operationEntry.getKey() instanceof String methodName)
                        || !HTTP_METHODS.contains(methodName.toLowerCase(Locale.ROOT))
                        || !(operationEntry.getValue() instanceof Map<?, ?> operation)) {
                    continue;
                }
                String method = methodName.toUpperCase(Locale.ROOT);
                String path = RestAnalysisSupport.normalizePath(declaredPath);
                String requestType = requestType(operation);
                String responseType = responseType(operation);
                String operationId = RestAnalysisSupport.string(operation.get("operationId"));
                String operationIdentity = operationId == null
                        ? method + ":" + path
                        : operationId;
                String symbolKey = "openapi:" + AnalyzerPipeline.sha256(
                        file.path() + ":" + operationIdentity);
                String endpointKey = RestAnalysisSupport.endpointKey(method, path);
                int line = operationLine(file.content(), declaredPath, methodName);
                boolean resolved = !RestAnalysisSupport.containsPlaceholder(path);
                double confidence = resolved ? 1.0 : 0.65;
                AnalyzedEvidence evidence = RestAnalysisSupport.evidence(
                        ANALYZER_NAME,
                        VERSION,
                        file.path(),
                        line,
                        line,
                        confidence,
                        "openapi-operation:" + endpointKey + ":" + operationIdentity);
                AnalyzedNode symbol = new AnalyzedNode(
                        NodeType.CODE_SYMBOL,
                        symbolKey,
                        RestAnalysisSupport.displayName(
                                operationId == null ? method + " " + path : operationId),
                        AnalysisJson.object(attributes(
                                "kind", "OPENAPI_OPERATION",
                                "operationId", operationId,
                                "httpMethod", method,
                                "path", path,
                                "requestType", requestType,
                                "responseType", responseType,
                                "document", file.path())),
                        evidence);
                AnalyzedNode endpoint = new AnalyzedNode(
                        NodeType.API_ENDPOINT,
                        endpointKey,
                        RestAnalysisSupport.displayName(method + " " + path),
                        AnalysisJson.object(attributes(
                                "direction", "INBOUND",
                                "origin", "OPENAPI",
                                "httpMethod", method,
                                "path", path,
                                "pathResolved", resolved,
                                "requestType", requestType,
                                "responseType", responseType,
                                "owningServiceId", file.serviceId().toString())),
                        evidence);
                AnalyzedRelation exposes = new AnalyzedRelation(
                        RelationType.EXPOSES_API,
                        RestAnalysisSupport.boundedKey("exposes:", symbolKey + "->" + endpointKey),
                        new NodeReference(NodeType.CODE_SYMBOL, symbolKey),
                        new NodeReference(NodeType.API_ENDPOINT, endpointKey),
                        AnalysisJson.object(attributes(
                                "declaration", "OPENAPI",
                                "httpMethod", method,
                                "path", path,
                                "requestType", requestType,
                                "responseType", responseType)),
                        evidence);
                if (identities.add("node:" + symbol.stableKey() + ":" + evidence.fingerprint())) {
                    nodes.add(symbol);
                }
                if (identities.add("node:" + endpoint.stableKey() + ":" + evidence.fingerprint())) {
                    nodes.add(endpoint);
                }
                if (identities.add("relation:" + exposes.stableKey() + ":" + evidence.fingerprint())) {
                    relations.add(exposes);
                }
            }
        }
        return new FileAnalysisResult(List.copyOf(nodes), List.copyOf(relations), List.of());
    }

    private static String requestType(Map<?, ?> operation) {
        if (operation.get("requestBody") instanceof Map<?, ?> requestBody) {
            String type = schemaFromContent(requestBody.get("content"));
            if (type != null) {
                return type;
            }
        }
        if (operation.get("parameters") instanceof List<?> parameters) {
            for (Object parameterValue : parameters) {
                if (parameterValue instanceof Map<?, ?> parameter
                        && "body".equals(parameter.get("in"))) {
                    String type = RestAnalysisSupport.simpleSchemaType(parameter.get("schema"));
                    if (type != null) {
                        return type;
                    }
                }
            }
        }
        return "none";
    }

    private static String responseType(Map<?, ?> operation) {
        if (!(operation.get("responses") instanceof Map<?, ?> responses)) {
            return "unknown";
        }
        return responses.entrySet().stream()
                .filter(entry -> entry.getKey() != null)
                .sorted(Comparator.comparing(entry -> entry.getKey().toString()))
                .filter(entry -> entry.getKey().toString().matches("2\\d\\d")
                        || entry.getKey().toString().equals("default"))
                .map(Map.Entry::getValue)
                .filter(Map.class::isInstance)
                .map(Map.class::cast)
                .map(response -> {
                    String fromContent = schemaFromContent(response.get("content"));
                    return fromContent == null
                            ? RestAnalysisSupport.simpleSchemaType(response.get("schema"))
                            : fromContent;
                })
                .filter(Objects::nonNull)
                .findFirst()
                .orElse("unknown");
    }

    private static String schemaFromContent(Object contentValue) {
        if (!(contentValue instanceof Map<?, ?> content)) {
            return null;
        }
        return content.entrySet().stream()
                .sorted(Comparator.comparing(entry -> String.valueOf(entry.getKey())))
                .map(Map.Entry::getValue)
                .filter(Map.class::isInstance)
                .map(Map.class::cast)
                .map(mediaType -> RestAnalysisSupport.simpleSchemaType(mediaType.get("schema")))
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
    }

    private static int operationLine(String content, String path, String method) {
        String[] lines = content.split("\\R", -1);
        int pathLine = -1;
        int pathIndent = -1;
        for (int index = 0; index < lines.length; index++) {
            String trimmed = lines[index].trim();
            if (trimmed.startsWith(path + ":")
                    || trimmed.startsWith("'" + path + "':")
                    || trimmed.startsWith("\"" + path + "\":")) {
                pathLine = index;
                pathIndent = indentation(lines[index]);
                break;
            }
        }
        if (pathLine < 0) {
            return 1;
        }
        for (int index = pathLine + 1; index < lines.length; index++) {
            if (!lines[index].isBlank() && indentation(lines[index]) <= pathIndent) {
                break;
            }
            String trimmed = lines[index].trim().toLowerCase(Locale.ROOT);
            if (trimmed.startsWith(method.toLowerCase(Locale.ROOT) + ":")
                    || trimmed.startsWith("\"" + method.toLowerCase(Locale.ROOT) + "\":")) {
                return index + 1;
            }
        }
        return pathLine + 1;
    }

    private static int indentation(String line) {
        int indentation = 0;
        while (indentation < line.length() && Character.isWhitespace(line.charAt(indentation))) {
            indentation++;
        }
        return indentation;
    }

    private static LinkedHashMap<String, Object> attributes(Object... pairs) {
        LinkedHashMap<String, Object> attributes = new LinkedHashMap<>();
        for (int index = 0; index < pairs.length; index += 2) {
            if (pairs[index + 1] != null) {
                attributes.put((String) pairs[index], pairs[index + 1]);
            }
        }
        return attributes;
    }
}
