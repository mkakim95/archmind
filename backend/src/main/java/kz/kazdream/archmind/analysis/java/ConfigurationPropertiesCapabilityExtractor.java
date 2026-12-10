package kz.kazdream.archmind.analysis.java;

import static kz.kazdream.archmind.analysis.java.JavaEventDataAstSupport.annotation;
import static kz.kazdream.archmind.analysis.java.JavaEventDataAstSupport.boundMembers;
import static kz.kazdream.archmind.analysis.java.JavaEventDataAstSupport.imports;
import static kz.kazdream.archmind.analysis.java.JavaEventDataAstSupport.qualifiedTypeName;
import static kz.kazdream.archmind.analysis.java.JavaEventDataAstSupport.topLevelAndNestedTypes;
import static kz.kazdream.archmind.analysis.java.JavaEventDataFactSupport.evidence;
import static kz.kazdream.archmind.analysis.java.JavaEventDataFactSupport.linkedAttributes;
import static kz.kazdream.archmind.analysis.java.JavaEventDataResolvedValues.canonicalProperty;
import static kz.kazdream.archmind.analysis.java.JavaEventDataResolvedValues.configurationPrefix;

import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.TypeDeclaration;
import java.util.List;
import java.util.Map;
import kz.kazdream.archmind.analysis.java.JavaEventDataResolvedValues.ResolvedValue;
import kz.kazdream.archmind.analysis.support.AnalysisJson;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedEvidence;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedNode;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.knowledge.domain.NodeType;

/** Extracts Spring configuration-properties bindings. */
final class ConfigurationPropertiesCapabilityExtractor
        implements JavaEventDataCapabilityExtractor {

    @Override
    public void extract(
            JavaEventDataExtractionInput input,
            JavaAnalysisCollector facts) {
        analyzeConfigurationProperties(
                input.ast(),
                facts);
    }

    @Override
    public void contributeContext(JavaEventDataContextInput input) {
        CompilationUnit unit = input.unit();
        if (!imports(
                unit,
                "org.springframework.boot.context.properties.ConfigurationProperties")) {
            return;
        }
        for (TypeDeclaration<?> declaration : topLevelAndNestedTypes(unit)) {
            annotation(declaration, "ConfigurationProperties")
                    .ifPresent(configuration -> {
                        ResolvedValue prefix = configurationPrefix(
                                configuration,
                                input.stringConstants().fields());
                        if (prefix.resolved()) {
                            String qualified =
                                    qualifiedTypeName(unit, declaration);
                            input.configurationPrefixes().put(
                                    declaration.getNameAsString(),
                                    canonicalProperty(prefix.value()));
                            input.configurationPrefixes().put(
                                    qualified,
                                    canonicalProperty(prefix.value()));
                        }
                    });
        }
    }

    private void analyzeConfigurationProperties(
            JavaAstExtractionContext ast,
            JavaAnalysisCollector facts) {
        IndexingFileInput file = ast.file();
        CompilationUnit unit = ast.unit();
        if (!imports(
                unit,
                "org.springframework.boot.context.properties.ConfigurationProperties")) {
            return;
        }
        Map<String, String> constants =
                ast.stringConstants().fields();
        for (TypeDeclaration<?> declaration : topLevelAndNestedTypes(unit)) {
            annotation(declaration, "ConfigurationProperties")
                    .ifPresent(configuration -> {
                        ResolvedValue prefix =
                                configurationPrefix(configuration, constants);
                        String qualified = qualifiedTypeName(unit, declaration);
                        List<String> members = boundMembers(declaration);
                        AnalyzedEvidence bindingEvidence = evidence(
                                file,
                                ast.line(declaration, true),
                                ast.line(declaration, false),
                                prefix.resolved() ? 1.0 : 0.7,
                                "configuration-properties:" + qualified);
                        facts.addNode(new AnalyzedNode(
                                NodeType.CODE_SYMBOL,
                                RestAnalysisSupport.boundedKey(
                                        "config-binding:",
                                        qualified),
                                RestAnalysisSupport.displayName(qualified),
                                AnalysisJson.object(linkedAttributes(
                                        "kind",
                                        "CONFIGURATION_PROPERTIES_BINDING",
                                        "qualifiedName",
                                        qualified,
                                        "prefix",
                                        prefix.value(),
                                        "prefixResolved",
                                        prefix.resolved(),
                                        "boundProperties",
                                        members,
                                        "owningServiceId",
                                        file.serviceId().toString())),
                                bindingEvidence));
                    });
        }
    }
}
