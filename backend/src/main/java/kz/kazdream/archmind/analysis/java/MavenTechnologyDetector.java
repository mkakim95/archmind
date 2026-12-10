package kz.kazdream.archmind.analysis.java;

import java.io.StringReader;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import kz.kazdream.archmind.indexing.application.port.out.RepositoryTechnologyDetector;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.indexing.domain.technology.FileTechnologyDetection;
import kz.kazdream.archmind.indexing.domain.technology.TechnologyCandidate;
import kz.kazdream.archmind.indexing.domain.technology.TechnologyCategory;
import kz.kazdream.archmind.indexing.domain.technology.TechnologyDetectionSignal;
import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;
import org.xml.sax.SAXParseException;

/**
 * Inert, external-entity-safe Maven detector for build tool and Spring Boot
 * declarations.
 */
@Component
public final class MavenTechnologyDetector implements RepositoryTechnologyDetector {

    static final String DETECTOR_NAME = "maven-technology";
    static final String VERSION = "1.0.0";
    private static final int MAX_MANIFEST_CHARACTERS = 2_000_000;
    private static final int MAX_PROPERTY_RESOLUTION_DEPTH = 12;
    private static final Pattern PROPERTY_REFERENCE =
            Pattern.compile("\\$\\{([A-Za-z0-9_.-]{1,120})}");
    private static final TechnologyCandidate MAVEN =
            new TechnologyCandidate(TechnologyCategory.BUILD_TOOL, "Maven", null);

    @Override
    public String name() {
        return DETECTOR_NAME;
    }

    @Override
    public String version() {
        return VERSION;
    }

    @Override
    public boolean supports(IndexingFileInput file) {
        return "pom.xml".equalsIgnoreCase(TechnologyDetectionSupport.baseName(file.path()))
                && !TechnologyDetectionSupport.excludedPath(file.path());
    }

    @Override
    public FileTechnologyDetection detect(IndexingFileInput file) {
        if (!supports(file)) {
            return FileTechnologyDetection.empty(file.path());
        }
        List<TechnologyDetectionSignal> signals = new ArrayList<>();
        signals.add(signal(MAVEN, 1, 1.0));
        if (file.content().length() > MAX_MANIFEST_CHARACTERS) {
            return new FileTechnologyDetection(file.path(), signals);
        }

        Optional<Document> parsed = parse(file.content());
        if (parsed.isEmpty()) {
            return new FileTechnologyDetection(file.path(), signals);
        }
        Element project = parsed.get().getDocumentElement();
        if (project == null || !"project".equals(localName(project))) {
            return new FileTechnologyDetection(file.path(), signals);
        }

        Map<String, String> properties = properties(project);
        List<BootDeclaration> declarations = springBootDeclarations(
                project, new SourceLocator(file.content()));
        if (!declarations.isEmpty()) {
            String detectedVersion = unambiguousVersion(declarations, properties).orElse(null);
            Integer sourceLine = sourceLine(declarations, properties, detectedVersion);
            signals.add(signal(
                    new TechnologyCandidate(
                            TechnologyCategory.FRAMEWORK, "Spring Boot", detectedVersion),
                    sourceLine,
                    1.0));
        }
        return new FileTechnologyDetection(file.path(), signals);
    }

    private TechnologyDetectionSignal signal(
            TechnologyCandidate candidate,
            Integer sourceLine,
            double confidence) {
        return new TechnologyDetectionSignal(
                candidate,
                confidence,
                1,
                sourceLine,
                DETECTOR_NAME,
                VERSION);
    }

    private static Optional<Document> parse(String content) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            var builder = factory.newDocumentBuilder();
            builder.setErrorHandler(new org.xml.sax.ErrorHandler() {
                @Override
                public void warning(SAXParseException exception) {}

                @Override
                public void error(SAXParseException exception) {}

                @Override
                public void fatalError(SAXParseException exception) {}
            });
            return Optional.of(builder.parse(new InputSource(new StringReader(content))));
        } catch (Exception ignored) {
            return Optional.empty();
        }
    }

    private static Map<String, String> properties(Element project) {
        Map<String, Set<String>> candidates = new HashMap<>();
        directChild(project, "properties").ifPresent(container -> {
            for (Element property : directChildren(container)) {
                String key = localName(property);
                String value = property.getTextContent();
                if (key.matches("[A-Za-z0-9_.-]{1,120}")
                        && value != null
                        && value.length() <= 240) {
                    candidates.computeIfAbsent(key, ignored -> new LinkedHashSet<>())
                            .add(value.strip());
                }
            }
        });
        Map<String, String> properties = new HashMap<>();
        candidates.forEach((key, values) -> {
            if (values.size() == 1) {
                properties.put(key, values.iterator().next());
            }
        });
        return Map.copyOf(properties);
    }

    private static List<BootDeclaration> springBootDeclarations(
            Element project,
            SourceLocator source) {
        List<BootDeclaration> declarations = new ArrayList<>();
        directChild(project, "parent")
                .filter(parent -> coordinate(
                        parent,
                        "org.springframework.boot",
                        "spring-boot-starter-parent"))
                .ifPresent(parent -> declarations.add(declaration(
                        parent, "spring-boot-starter-parent", source)));

        for (Element dependency : descendants(project, "dependency")) {
            if (hasAncestor(dependency, "plugin")
                    || hasAncestor(dependency, "profile")
                    || "test".equals(childText(dependency, "scope").orElse(null))) {
                continue;
            }
            String group = childText(dependency, "groupId").orElse("");
            String artifact = childText(dependency, "artifactId").orElse("");
            if ("org.springframework.boot".equals(group)
                    && !artifact.equals("spring-boot-starter-test")
                    && (artifact.equals("spring-boot")
                            || artifact.equals("spring-boot-dependencies")
                            || artifact.equals("spring-boot-starter")
                            || artifact.startsWith("spring-boot-starter-"))) {
                declarations.add(declaration(dependency, artifact, source));
            }
        }

        for (Element plugin : descendants(project, "plugin")) {
            if (!hasAncestor(plugin, "pluginManagement")
                    && !hasAncestor(plugin, "profile")
                    && coordinate(
                    plugin,
                    "org.springframework.boot",
                    "spring-boot-maven-plugin")) {
                declarations.add(declaration(
                        plugin, "spring-boot-maven-plugin", source));
            }
        }
        return List.copyOf(declarations);
    }

    private static boolean hasAncestor(Element element, String name) {
        Node parent = element.getParentNode();
        while (parent instanceof Element parentElement) {
            if (name.equals(localName(parentElement))) {
                return true;
            }
            parent = parentElement.getParentNode();
        }
        return false;
    }

    private static boolean coordinate(
            Element element,
            String expectedGroup,
            String expectedArtifact) {
        return childText(element, "groupId").filter(expectedGroup::equals).isPresent()
                && childText(element, "artifactId").filter(expectedArtifact::equals).isPresent();
    }

    private static BootDeclaration declaration(
            Element element,
            String marker,
            SourceLocator source) {
        String rawVersion = childText(element, "version").orElse(null);
        return new BootDeclaration(
                rawVersion,
                source.lineOfCoordinate(
                        localName(element),
                        "org.springframework.boot",
                        marker));
    }

    private static Optional<String> unambiguousVersion(
            List<BootDeclaration> declarations,
            Map<String, String> properties) {
        Set<String> versions = new LinkedHashSet<>();
        boolean unresolvedExplicitVersion = false;
        for (BootDeclaration declaration : declarations) {
            if (declaration.rawVersion() == null) {
                continue;
            }
            Optional<String> resolved = resolveVersion(
                    declaration.rawVersion(),
                    properties,
                    new HashSet<>(),
                    0);
            if (resolved.isPresent()) {
                versions.add(resolved.get());
            } else {
                unresolvedExplicitVersion = true;
            }
        }
        return versions.size() == 1 && !unresolvedExplicitVersion
                ? Optional.of(versions.iterator().next())
                : Optional.empty();
    }

    private static Integer sourceLine(
            List<BootDeclaration> declarations,
            Map<String, String> properties,
            String detectedVersion) {
        return declarations.stream()
                .filter(declaration -> detectedVersion == null
                        || resolveVersion(
                                        declaration.rawVersion(),
                                        properties,
                                        new HashSet<>(),
                                        0)
                                .filter(detectedVersion::equals)
                                .isPresent())
                .map(BootDeclaration::sourceLine)
                .filter(java.util.Objects::nonNull)
                .min(Integer::compareTo)
                .orElse(null);
    }

    private static Optional<String> resolveVersion(
            String rawValue,
            Map<String, String> properties,
            Set<String> visited,
            int depth) {
        if (rawValue == null) {
            return Optional.empty();
        }
        Optional<String> literal = TechnologyDetectionSupport.exactVersion(rawValue);
        if (literal.isPresent()) {
            return literal;
        }
        if (depth >= MAX_PROPERTY_RESOLUTION_DEPTH) {
            return Optional.empty();
        }
        Matcher reference = PROPERTY_REFERENCE.matcher(rawValue.strip());
        if (!reference.matches()) {
            return Optional.empty();
        }
        String property = reference.group(1);
        if (!visited.add(property)) {
            return Optional.empty();
        }
        String propertyValue = properties.get(property);
        return propertyValue == null
                ? Optional.empty()
                : resolveVersion(propertyValue, properties, visited, depth + 1);
    }

    private static Optional<Element> directChild(Element parent, String name) {
        for (Element child : directChildren(parent)) {
            if (name.equals(localName(child))) {
                return Optional.of(child);
            }
        }
        return Optional.empty();
    }

    private static List<Element> directChildren(Element parent) {
        List<Element> children = new ArrayList<>();
        NodeList nodes = parent.getChildNodes();
        for (int index = 0; index < nodes.getLength(); index++) {
            Node node = nodes.item(index);
            if (node instanceof Element element) {
                children.add(element);
            }
        }
        return children;
    }

    private static List<Element> descendants(Element parent, String name) {
        List<Element> matches = new ArrayList<>();
        ArrayDeque<Element> pending = new ArrayDeque<>();
        List<Element> children = directChildren(parent);
        for (int index = children.size() - 1; index >= 0; index--) {
            pending.push(children.get(index));
        }
        while (!pending.isEmpty()) {
            Element element = pending.pop();
            if (name.equals(localName(element))) {
                matches.add(element);
            }
            List<Element> nested = directChildren(element);
            for (int index = nested.size() - 1; index >= 0; index--) {
                pending.push(nested.get(index));
            }
        }
        return matches;
    }

    private static Optional<String> childText(Element parent, String name) {
        return directChild(parent, name)
                .map(Element::getTextContent)
                .map(String::strip)
                .filter(value -> !value.isEmpty());
    }

    private static String localName(Node node) {
        String local = node.getLocalName();
        return local == null ? node.getNodeName() : local;
    }

    private record BootDeclaration(String rawVersion, Integer sourceLine) {}

    private static final class SourceLocator {

        private static final Pattern NON_CODE_XML =
                Pattern.compile("(?s)<!--.*?-->|<!\\[CDATA\\[.*?]]>");
        private final String content;
        private final Map<String, Integer> nextOffsets = new HashMap<>();

        private SourceLocator(String content) {
            this.content = withoutNonCodeXml(content);
        }

        private Integer lineOfCoordinate(
                String elementName,
                String group,
                String artifact) {
            String key = elementName + ":" + group + ":" + artifact;
            Pattern block = Pattern.compile(
                    "(?s)<(?:[A-Za-z_][A-Za-z0-9_.-]*:)?"
                            + Pattern.quote(elementName)
                            + "\\b[^>]*>(.*?)</(?:[A-Za-z_][A-Za-z0-9_.-]*:)?"
                            + Pattern.quote(elementName)
                            + "\\s*>");
            Matcher blocks = block.matcher(content);
            int from = nextOffsets.getOrDefault(key, 0);
            while (blocks.find(from)) {
                String body = blocks.group(1);
                Matcher groupTag = valueTag("groupId", group).matcher(body);
                Matcher artifactTag = valueTag("artifactId", artifact).matcher(body);
                if (groupTag.find() && artifactTag.find()) {
                    nextOffsets.put(key, blocks.end());
                    return TechnologyDetectionSupport.lineAt(
                            content,
                            blocks.start(1) + artifactTag.start());
                }
                from = blocks.end();
            }
            return null;
        }

        private static Pattern valueTag(String name, String value) {
            return Pattern.compile(
                    "<(?:[A-Za-z_][A-Za-z0-9_.-]*:)?"
                            + Pattern.quote(name)
                            + "\\b[^>]*>\\s*"
                            + Pattern.quote(value)
                            + "\\s*</(?:[A-Za-z_][A-Za-z0-9_.-]*:)?"
                            + Pattern.quote(name)
                            + "\\s*>");
        }

        private static String withoutNonCodeXml(String source) {
            StringBuilder sanitized = new StringBuilder(source);
            Matcher matcher = NON_CODE_XML.matcher(source);
            while (matcher.find()) {
                for (int index = matcher.start(); index < matcher.end(); index++) {
                    char character = sanitized.charAt(index);
                    if (character != '\n' && character != '\r') {
                        sanitized.setCharAt(index, ' ');
                    }
                }
            }
            return sanitized.toString();
        }
    }
}
