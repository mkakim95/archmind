package kz.kazdream.archmind.analysis.asyncapi;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import kz.kazdream.archmind.analysis.asyncapi.AsyncApiParser.Location;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.composer.Composer;
import org.yaml.snakeyaml.error.Mark;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.SequenceNode;
import org.yaml.snakeyaml.nodes.Tag;
import org.yaml.snakeyaml.parser.ParserImpl;
import org.yaml.snakeyaml.reader.StreamReader;
import org.yaml.snakeyaml.resolver.Resolver;
import tools.jackson.core.ObjectReadContext;
import tools.jackson.core.json.JsonFactory;

/** Snapshot-local projection. SnakeYAML source buffers and unrelated scalar contents are never retained. */
final class AsyncApiDocument {
    private static final Set<String> TEXT = Set.of("asyncapi", "$ref", "address", "action", "operationId", "messageId", "name", "location");
    private static final Set<String> FIELDS = Set.of("channels", "operations", "message", "messages", "subscribe",
            "publish", "oneOf", "channel", "reply", "payload", "headers", "traits");
    private static final int MAX_CHARS = 1_048_576;
    private static final JsonFactory JSON = new JsonFactory();
    private static final Set<String> NAMED_SLOTS = Set.of("channels", "messages", "operations");

    // YAML 1.2 core schema (section 10.3.2). Explicit tags and quoted scalars are handled by the composer.
    private static final Resolver CORE_SCHEMA = new Resolver() {
        @Override
        protected void addImplicitResolvers() {
            addImplicitResolver(Tag.NULL, Pattern.compile("null|Null|NULL|~|"), "nN~\0");
            addImplicitResolver(Tag.BOOL, Pattern.compile("true|True|TRUE|false|False|FALSE"), "tTfF");
            addImplicitResolver(Tag.INT, Pattern.compile("[-+]?[0-9]++|0o[0-7]++|0x[0-9a-fA-F]++"),
                    "-+0123456789", Integer.MAX_VALUE);
            addImplicitResolver(Tag.FLOAT, Pattern.compile("[-+]?(?:\\.[0-9]++|[0-9]++(?:\\.[0-9]*+)?)(?:[eE][-+]?[0-9]++)?"
                    + "|[-+]?\\.(?:inf|Inf|INF)|\\.(?:nan|NaN|NAN)"), "-+.0123456789", Integer.MAX_VALUE);
            addImplicitResolver(Tag.MERGE, MERGE, "<");
        }
    };

    private final String path;
    private int nodeCount;

    private AsyncApiDocument(String path) {
        this.path = path;
    }

    static Value parse(String path, String content) {
        if (content == null || content.length() > MAX_CHARS) {
            return null;
        }
        LoaderOptions options = new LoaderOptions();
        options.setCodePointLimit(MAX_CHARS);
        options.setNestingDepthLimit(64);
        options.setMaxAliasesForCollections(0);
        try {
            if (path.toLowerCase(Locale.ROOT).endsWith(".json") && !validJson(content)) {
                return null;
            }
            var parser = new ParserImpl(new StreamReader(content), options);
            Node root = new Composer(parser, CORE_SCHEMA, options).getSingleNode();
            if (!(root instanceof MappingNode || root instanceof SequenceNode)) {
                return null;
            }
            var document = new AsyncApiDocument(path);
            return document.project(root, root.getStartMark(), null, false);
        } catch (RuntimeException malformed) {
            return null;
        }
    }

    private static boolean validJson(String content) {
        try (var parser = JSON.createParser(ObjectReadContext.empty(), content)) {
            if (parser.nextToken() == null) {
                return false;
            }
            parser.skipChildren();
            return parser.nextToken() == null;
        }
    }

    private Value project(Node node, Mark declaration, String field, boolean keep) {
        if (++nodeCount > 32_768 || node.getAnchor() != null) {
            throw new IllegalArgumentException("Unsupported document size or YAML anchor");
        }
        int first = declaration.getLine() + 1;
        var location = new Location(path, first, first);
        if (node instanceof ScalarNode scalar) {
            Mark end = scalar.getEndMark();
            int last = end.getLine() + (end.getColumn() == 0 ? 0 : 1);
            String text = field != null && TEXT.contains(field) && Tag.STR.equals(scalar.getTag())
                    && !scalar.getValue().isBlank() ? scalar.getValue() : null;
            return keep ? new Value(new Location(path, first, Math.max(first, last)), text, null, null) : null;
        }
        if (node instanceof SequenceNode array && Tag.SEQ.equals(node.getTag())) {
            var items = new ArrayList<Value>();
            boolean hasRelevantItem = false;
            for (Node item : array.getValue()) {
                Value projected = project(item, item.getStartMark(), null, false);
                hasRelevantItem |= projected != null;
                items.add(projected);
            }
            return keep || hasRelevantItem ? new Value(location, null, null, items) : null;
        }
        if (!(node instanceof MappingNode object) || !Tag.MAP.equals(node.getTag())) {
            throw new IllegalArgumentException("Unsupported YAML object");
        }
        var fields = new LinkedHashMap<String, Value>();
        var seen = new HashSet<String>();
        for (var entry : object.getValue()) {
            if (!(entry.getKeyNode() instanceof ScalarNode key) || !seen.add(key.getValue())
                    || key.getAnchor() != null || Tag.MERGE.equals(key.getTag())) {
                throw new IllegalArgumentException("Unsupported or duplicate YAML key");
            }
            String name = key.getValue();
            if (Tag.STR.equals(key.getTag())) {
                boolean keepField = TEXT.contains(name) || FIELDS.contains(name)
                        || (field != null && NAMED_SLOTS.contains(field));
                Value child = project(entry.getValueNode(), key.getStartMark(), name, keepField);
                if (child != null) {
                    fields.put(name, child);
                }
            }
        }
        return keep || !fields.isEmpty() ? new Value(location, null, fields, null) : null;
    }

    // Object identity distinguishes two identically shaped messages declared in different channel slots.
    static final class Value {
        final Location location;
        final String text;
        final Map<String, Value> fields;
        final List<Value> elements;

        Value(Location location, String text, Map<String, Value> fields, List<Value> elements) {
            this.location = location;
            this.text = text;
            this.fields = fields;
            this.elements = elements;
        }

        Value field(String name) {
            return fields == null ? null : fields.get(name);
        }

        Map<String, Value> entries(String name) {
            Value child = field(name);
            return child == null || child.fields == null ? Map.of() : child.fields;
        }

        String text(String name) {
            Value child = field(name);
            return child == null ? null : child.text;
        }

        Value child(String token) {
            if (fields != null) {
                return fields.get(token);
            }
            if (elements == null || !token.matches("0|[1-9][0-9]{0,8}")) {
                return null;
            }
            int index = Integer.parseInt(token);
            return index < elements.size() ? elements.get(index) : null;
        }
    }
}
