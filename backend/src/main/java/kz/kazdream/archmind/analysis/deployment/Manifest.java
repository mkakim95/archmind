package kz.kazdream.archmind.analysis.deployment;

import java.io.StringReader;
import java.util.*;
import kz.kazdream.archmind.indexing.domain.analysis.AnalysisInput.Origin;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.nodes.*;

/** Compose only. Never construct application objects or expand aliases or YAML merge keys. */
record Manifest(Node node, Origin origin, Map<String, Manifest> fields, List<Manifest> items) {
    static List<Manifest> parse(IndexingFileInput file, String text, String adapter) {
        var options = new LoaderOptions();
        options.setMaxAliasesForCollections(0);
        options.setNestingDepthLimit(32);
        options.setCodePointLimit(524288);
        var yaml = new Yaml(new SafeConstructor(options));
        List<Manifest> docs = new ArrayList<>();
        for (Node node : yaml.composeAll(new StringReader(text))) {
            if (docs.size() >= 64 || !(node instanceof MappingNode)) throw new IllegalArgumentException();
            docs.add(convert(node, file, adapter, new IdentityHashMap<>()));
        }
        return docs;
    }

    private static Manifest convert(Node node, IndexingFileInput file, String adapter, Map<Node, Boolean> visited) {
        if (visited.put(node, true) != null || visited.size() > 20000 || node.getAnchor() != null) {
            throw new IllegalArgumentException();
        }
        var fields = new LinkedHashMap<String, Manifest>();
        var items = new ArrayList<Manifest>();
        if (node instanceof MappingNode mapping && Tag.MAP.equals(node.getTag())) {
            for (var entry : mapping.getValue()) {
                if (!(entry.getKeyNode() instanceof ScalarNode key) || !Tag.STR.equals(key.getTag())
                        || key.getAnchor() != null || fields.containsKey(key.getValue())) throw new IllegalArgumentException();
                fields.put(key.getValue(), convert(entry.getValueNode(), file, adapter, visited));
            }
        } else if (node instanceof SequenceNode sequence && Tag.SEQ.equals(node.getTag())) {
            for (var item : sequence.getValue()) items.add(convert(item, file, adapter, visited));
        } else if (!(node instanceof ScalarNode) || !Set.of(Tag.STR, Tag.INT, Tag.FLOAT, Tag.BOOL, Tag.NULL)
                .contains(node.getTag())) throw new IllegalArgumentException();
        int start = node.getStartMark().getLine() + 1;
        int end = node.getEndMark().getLine() + (node.getEndMark().getColumn() == 0 ? 0 : 1);
        return new Manifest(node, new Origin(file.repositoryId(), file.commitSha(), file.path(), start,
                Math.max(start, end), adapter, KubernetesAnalyzer.VERSION), fields, items);
    }

    Manifest at(String... keys) {
        Manifest current = this;
        for (String key : keys) {
            if (current == null) return null;
            current = current.fields.get(key);
        }
        return current;
    }

    String text(String... keys) {
        Manifest value = at(keys);
        return value != null && value.node instanceof ScalarNode scalar && !Tag.NULL.equals(scalar.getTag())
                ? scalar.getValue() : null;
    }

    List<Manifest> list(String key) {
        var value = at(key);
        if (value == null) return List.of();
        if (!(value.node instanceof SequenceNode)) throw new IllegalArgumentException();
        return value.items;
    }
}
