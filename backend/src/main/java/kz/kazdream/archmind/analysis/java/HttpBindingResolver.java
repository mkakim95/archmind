package kz.kazdream.archmind.analysis.java;

import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.expr.Expression;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import kz.kazdream.archmind.indexing.domain.analysis.AnalysisInput;
import kz.kazdream.archmind.indexing.domain.analysis.AnalysisInput.State;
import kz.kazdream.archmind.indexing.domain.analysis.ContentDigest;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext;

/** Resolve only the authority and path. User info, query, fragment and computed expressions never leave this adapter. */
final class HttpBindingResolver {
    static final String LOCAL = "spring-http-local";
    static final String REST_TEMPLATE = "org.springframework.web.client.RestTemplate";
    static final String WEB_CLIENT = "org.springframework.web.reactive.function.client.WebClient";
    static final String REST_CLIENT = "org.springframework.web.client.RestClient";
    static final String CONTEXT_PATH = "server.servlet.context-path";
    private static final Pattern PROPERTY = Pattern.compile("^\\$\\{([a-zA-Z_][a-zA-Z0-9._-]*)}(/.*)?$");
    private final RepositoryAnalysisContext context;
    private final HttpReceiverScope scope;
    private final JavaAstExtractionContext ast;
    private final boolean selectedEnvironment;

    HttpBindingResolver(JavaAstExtractionContext ast, RepositoryAnalysisContext context, boolean selectedEnvironment) {
        this.selectedEnvironment = selectedEnvironment;
        this.ast = ast;
        this.context = context;
        this.scope = new HttpReceiverScope(ast.unit());
    }

    record Binding(String path, String target, String identity, List<AnalysisInput> inputs,
                   String targetProperty, String targetPath) {
        boolean resolved() {
            return identity != null;
        }
    }

    record Endpoint(String path, boolean resolved, AnalysisInput input) {}

    // Repository collection also sees inactive profiles and deployment files. Only an
    // explicitly selected projection may use these as evidence for a confirmed destination.
    private String propertyValue(AnalysisInput input) {
        if (input.state() != State.RESOLVED) return null;
        if (!selectedEnvironment) {
            for (var origin : input.origins()) {
                if (!origin.path().matches("(?:.*/)?(?:application|bootstrap)\\.(?:yml|yaml|properties)")) return null;
                for (var declaration : context.contributions(origin.path())) {
                    if (declaration.key().equals("spring.config.activate.on-profile")
                            || declaration.key().equals("spring.profiles")
                            || declaration.id().equals(input.id()) && declaration.value() != null
                                    && declaration.value().contains("${")) return null;
                }
            }
        }
        return context.configurationProperties().get(input.key());
    }

    Endpoint endpoint(String path) {
        var input = context.input(SpringConfigurationFileAnalyzer.PROPERTY, CONTEXT_PATH);
        var prefix = propertyValue(input);
        boolean resolved = input.state() == State.RESOLVED && prefix != null
                && (prefix.isEmpty() || prefix.matches("/[a-zA-Z0-9./_~-]*"));
        return new Endpoint(resolved ? RestAnalysisSupport.combinePaths(prefix, path) : path,
                resolved || input.state() == State.MISSING, input);
    }

    String value(Expression expression) {
        return scope.value(expression);
    }

    Optional<Expression> initializer(Expression reference) {
        return scope.initializer(reference);
    }

    AnalysisInput local(String source, Node node) {
        var file = ast.file();
        var origin = new AnalysisInput.Origin(file.repositoryId(), file.commitSha(), file.path(),
                ast.line(node, true), ast.line(node, false),
                JavaRestFileAnalyzer.ANALYZER_NAME, JavaRestFileAnalyzer.VERSION);
        return new AnalysisInput(LOCAL, source, State.RESOLVED, ContentDigest.sha256(source), List.of(origin));
    }

    final class Receiver {
        private final String base;
        private final AnalysisInput bean;
        private final boolean unsupported;
        private final List<AnalysisInput> construction;

        Receiver(HttpReceiverScope.Source source, String type, Expression site) {
            var origins = new ArrayList<AnalysisInput.Origin>();
            var current = initializer(site).or(() -> scope.builderInitializer(site, type));
            while (current.isPresent() && origins.size() < 16) {
                var node = current.get();
                var file = ast.file();
                origins.add(new AnalysisInput.Origin(file.repositoryId(), file.commitSha(), file.path(),
                        ast.line(node, true), ast.line(node, false),
                        JavaRestFileAnalyzer.ANALYZER_NAME, JavaRestFileAnalyzer.VERSION));
                current = initializer(node).or(() -> scope.builderInitializer(node, type));
            }
            construction = origins.isEmpty() ? List.of() : List.of(new AnalysisInput(LOCAL,
                    "client:" + site.getRange(), State.RESOLVED, ContentDigest.sha256(type), origins));
            bean = source.qualifier() == null ? null : context.input(HttpBeanCollector.NAMESPACE,
                    type + ":" + source.qualifier());
            base = bean == null ? source.base() : bean.state() != State.RESOLVED ? null
                    : context.contributions(bean.origins().getFirst().path()).stream()
                    .filter(c -> c.id().equals(bean.id())).map(c -> c.value()).findFirst().orElse(null);
            unsupported = source.unsupported();
        }

        boolean unsupported() {
            return unsupported;
        }

        Binding resolve(String path) {
            var binding = HttpBindingResolver.this.resolve(base, path);
            if ((bean == null && construction.isEmpty()) || RestAnalysisSupport.isAbsoluteUrl(path)) {
                return binding;
            }
            var inputs = new ArrayList<>(binding.inputs());
            if (bean != null) inputs.add(bean);
            inputs.addAll(construction);
            return new Binding(binding.path(), binding.target(), binding.identity(),
                    List.copyOf(inputs), binding.targetProperty(), binding.targetPath());
        }
    }

    Optional<Receiver> receiver(Expression expression, String type) {
        return scope.source(expression, type).map(source -> new Receiver(source, type, expression));
    }

    Binding feign(String name, String explicit, String path) {
        if (explicit != null) {
            return resolve(explicit, path);
        }
        if (name != null && name.matches("[A-Za-z0-9][A-Za-z0-9.-]*")) {
            var key = "spring.cloud.openfeign.client.config."
                    + SpringConfigurationFileAnalyzer.canonicalKey(name) + ".url";
            var input = context.input(SpringConfigurationFileAnalyzer.PROPERTY, key);
            if (input.state() == State.MISSING) {
                String safe = validPath(path) ? path : null;
                return new Binding(safe, safe, safe == null ? null : name, List.of(input), null, null);
            }
            return resolve("${" + key + "}", path);
        }
        return resolve(name, path);
    }

    Binding resolve(String base, String path) {
        if (path == null || path.contains("#{")) {
            return new Binding(null, null, null, List.of(), null, null);
        }
        path = stripSuffix(path);
        if (RestAnalysisSupport.isAbsoluteUrl(path) || path.startsWith("${")) {
            base = path;
            path = "";
        }
        return resolveTarget(stripSuffix(base), path);
    }

    private Binding resolveTarget(String base, String path) {
        List<AnalysisInput> inputs = List.of();
        String property = null;
        var matcher = PROPERTY.matcher(base);
        if (matcher.matches() && !ConfigurationSecurity.secretKey(matcher.group(1))) {
            property = SpringConfigurationFileAnalyzer.canonicalKey(matcher.group(1));
            var input = context.input(SpringConfigurationFileAnalyzer.PROPERTY, property);
            inputs = List.of(input);
            path = RestAnalysisSupport.combinePaths(matcher.group(2), path);
            base = stripSuffix(propertyValue(input));
        }
        String relative = validPath(path) ? RestAnalysisSupport.normalizePath(path) : null;
        String safe = safeBase(base);
        if (safe == null || !RestAnalysisSupport.isAbsoluteUrl(safe) || relative == null) {
            return new Binding(relative, relative, null, inputs, property, property == null ? null : relative);
        }
        String target = RestAnalysisSupport.qualifiedUrl(safe, path.isEmpty() ? null : path);
        return new Binding(RestAnalysisSupport.pathFromTarget(target), target,
                RestAnalysisSupport.targetIdentity(target), inputs, property, property == null ? null : relative);
    }

    static String safeBase(String base) {
        if (base == null) return null;
        base = stripSuffix(base);
        var matcher = PROPERTY.matcher(base);
        if (matcher.matches() && !ConfigurationSecurity.secretKey(matcher.group(1))
                && (matcher.group(2) == null || validPath(matcher.group(2)))) {
            return base;
        }
        if (!RestAnalysisSupport.isAbsoluteUrl(base)) return null;
        int slash = base.indexOf('/', base.indexOf("://") + 3);
        String authority = slash < 0 ? base : base.substring(0, slash);
        String path = slash < 0 ? "" : base.substring(slash);
        try {
            var uri = URI.create(authority);
            if (uri.getHost() == null || uri.getPort() == 0 || uri.getPort() > 65535 || !validPath(path)) return null;
            return uri.getScheme() + "://" + uri.getHost() + (uri.getPort() < 0 ? "" : ":" + uri.getPort()) + path;
        } catch (IllegalArgumentException malformed) {
            return null;
        }
    }

    private static boolean validPath(String path) {
        return !path.contains("//") && !path.contains("%") && !path.contains("\\")
                && !List.of(path.split("/")).contains("..") && !List.of(path.split("/")).contains(".") && !path.contains("://") && !path.contains("{unresolved:")
                && !RestAnalysisSupport.containsPlaceholder(path) && !path.contains("@")
                && ConfigurationSecurity.safeValue("path", path) != null;
    }

    private static String stripSuffix(String value) {
        return value == null ? "" : value.split("[?#]", 2)[0];
    }
}
