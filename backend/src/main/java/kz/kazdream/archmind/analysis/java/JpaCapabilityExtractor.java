package kz.kazdream.archmind.analysis.java;

import static kz.kazdream.archmind.analysis.java.JavaDatabaseFacts.addTableFacts;
import static kz.kazdream.archmind.analysis.java.JavaDatabaseFacts.addTableRelation;
import static kz.kazdream.archmind.analysis.java.JavaEventDataAstSupport.annotation;
import static kz.kazdream.archmind.analysis.java.JavaEventDataAstSupport.annotationExpression;
import static kz.kazdream.archmind.analysis.java.JavaEventDataAstSupport.annotationExpressions;
import static kz.kazdream.archmind.analysis.java.JavaEventDataAstSupport.imports;
import static kz.kazdream.archmind.analysis.java.JavaEventDataAstSupport.importsPersistence;
import static kz.kazdream.archmind.analysis.java.JavaEventDataAstSupport.qualifiedTypeName;
import static kz.kazdream.archmind.analysis.java.JavaEventDataAstSupport.simpleName;
import static kz.kazdream.archmind.analysis.java.JavaEventDataFactSupport.evidence;
import static kz.kazdream.archmind.analysis.java.JavaEventDataFactSupport.linkedAttributes;
import static kz.kazdream.archmind.analysis.java.JavaEventDataResolvedValues.annotationValue;
import static kz.kazdream.archmind.analysis.java.JavaEventDataResolvedValues.resolveConstant;

import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.expr.Expression;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import kz.kazdream.archmind.analysis.java.JavaEventDataResolvedValues.ResolvedValue;
import kz.kazdream.archmind.analysis.support.AnalysisJson;
import kz.kazdream.archmind.analysis.support.DatabaseTableFacts;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedEvidence;
import kz.kazdream.archmind.indexing.domain.analysis.AnalyzedNode;
import kz.kazdream.archmind.indexing.domain.analysis.IndexingFileInput;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext;
import kz.kazdream.archmind.indexing.domain.analysis.RepositoryAnalysisContext.DatabaseTableMapping;
import kz.kazdream.archmind.knowledge.domain.NodeType;
import kz.kazdream.archmind.knowledge.domain.RelationType;

/** Extracts JPA entity, table, column, and repository capabilities. */
final class JpaCapabilityExtractor implements JavaEventDataCapabilityExtractor {

    @Override
    public void extract(
            JavaEventDataExtractionInput input,
            JavaAnalysisCollector facts) {
        analyzeJpaEntities(
                input.ast(),
                input.ast().stringConstants().fields(),
                input.repositoryContext(),
                facts);
        analyzeJpaRepositories(
                input.ast(),
                input.repositoryContext(),
                facts);
    }

    @Override
    public void contributeContext(JavaEventDataContextInput input) {
        CompilationUnit unit = input.unit();
        if (!importsPersistence(unit)) {
            return;
        }
        for (ClassOrInterfaceDeclaration declaration
                : unit.findAll(ClassOrInterfaceDeclaration.class)) {
            if (annotation(declaration, "Entity").isPresent()) {
                var mapping = explicitEntityTable(unit, declaration, input.stringConstants().fields());
                input.declare(declaration, JavaEventDataFileAnalyzer.ENTITY,
                        mapping.map(JavaEventDataFileAnalyzer.JSON::writeValueAsString).orElse(null));
            }
        }
    }

    private static Optional<DatabaseTableMapping> explicitEntityTable(
            CompilationUnit unit,
            ClassOrInterfaceDeclaration declaration,
            Map<String, String> constants) {
        if (annotation(declaration, "Entity").isEmpty()) {
            return Optional.empty();
        }
        Optional<AnnotationExpr> table = annotation(declaration, "Table");
        if (table.isEmpty()) {
            return Optional.empty();
        }
        ResolvedValue name = annotationValue(table.get(), "name", "value", constants);
        if (!name.resolved() || name.value().isBlank()) {
            return Optional.empty();
        }
        ResolvedValue schema = annotationValue(table.get(), "schema", "schema", constants);
        return Optional.of(new DatabaseTableMapping(
                "UNRESOLVED", null,
                schema.resolved() && !schema.value().isBlank() ? schema.value() : null,
                name.value(), true));
    }

    private void analyzeJpaEntities(
            JavaAstExtractionContext ast,
            Map<String, String> constants,
            RepositoryAnalysisContext context,
            JavaAnalysisCollector facts) {
        IndexingFileInput file = ast.file();
        CompilationUnit unit = ast.unit();
        if (!importsPersistence(unit)) {
            return;
        }
        for (ClassOrInterfaceDeclaration declaration
                : unit.findAll(ClassOrInterfaceDeclaration.class)) {
            if (annotation(declaration, "Entity").isEmpty()) {
                continue;
            }
            String qualified = qualifiedTypeName(unit, declaration);
            Optional<DatabaseTableMapping> mapping =
                    explicitEntityTable(unit, declaration, constants);
            Optional<DatabaseTableMapping> confirmedMapping =
                    mapping.map(value -> DatabaseTableFacts.confirmed(
                            value,
                            context));
            AnalyzedEvidence entityEvidence = evidence(
                    file,
                    ast.line(declaration, true),
                    ast.line(declaration, false),
                    mapping.isPresent() ? 1.0 : 0.6,
                    "jpa-entity:" + qualified)
                    .withInputs(mapping.isEmpty() ? List.of() : DatabaseTableFacts.primaryIdentity(context).inputs());
            facts.addNode(new AnalyzedNode(
                    NodeType.CODE_SYMBOL,
                    RestAnalysisSupport.boundedKey("jpa-entity:", qualified),
                    RestAnalysisSupport.displayName(qualified),
                    AnalysisJson.object(linkedAttributes(
                            "kind", "JPA_ENTITY",
                            "qualifiedName", qualified,
                            "tableResolved", mapping.isPresent(),
                            "unresolvedReason", mapping.isEmpty()
                                    ? "RUNTIME_NAMING_STRATEGY"
                                    : null,
                            "databaseType", confirmedMapping
                                    .map(DatabaseTableMapping::databaseType)
                                    .orElse(null),
                            "database", confirmedMapping
                                    .map(DatabaseTableMapping::database)
                                    .orElse(null),
                            "schema", confirmedMapping
                                    .map(DatabaseTableMapping::schema)
                                    .orElse(null),
                            "table", confirmedMapping
                                    .map(DatabaseTableMapping::table)
                                    .orElse(null),
                            "owningServiceId", file.serviceId().toString())),
                    entityEvidence));
            Map<String, Object> definition = linkedAttributes(
                    "source", "JPA_ENTITY",
                    "authority", "MAPPED",
                    "entity", qualified,
                    "columns", jpaColumns(declaration, constants));
            mapping.ifPresent(table -> addTableFacts(
                    file,
                    table,
                    entityEvidence,
                    context,
                    Map.of("definition", definition),
                    facts));
        }
    }

    /**
     * Emits only mappings supported by the entity source itself. Java types are
     * not promoted to guessed database types.
     */
    private static List<Map<String, Object>> jpaColumns(
            ClassOrInterfaceDeclaration declaration,
            Map<String, String> constants) {
        if (usesPropertyAccess(declaration)) {
            return List.of();
        }
        boolean fieldAccess = declaration.getFields().stream()
                .anyMatch(field -> annotation(field, "Id").isPresent()
                        || annotation(field, "EmbeddedId").isPresent())
                || declaresAccess(declaration, "FIELD");
        if (!declaration.getExtendedTypes().isEmpty() && !fieldAccess) {
            return List.of();
        }
        List<Map<String, Object>> columns = new ArrayList<>();
        for (FieldDeclaration field : declaration.getFields()) {
            if (field.isStatic()
                    || field.isTransient()
                    || annotation(field, "Transient").isPresent()
                    || requiresJpaExpansion(field)
                    || collectionAssociation(field)) {
                continue;
            }
            Optional<AnnotationExpr> column = annotation(field, "Column");
            Optional<AnnotationExpr> joinColumn =
                    annotation(field, "JoinColumn");
            if (!fieldAccess && column.isEmpty() && joinColumn.isEmpty()) {
                continue;
            }
            if (toOneAssociation(field) && joinColumn.isEmpty()) {
                continue;
            }
            AnnotationExpr mapping =
                    column.orElseGet(() -> joinColumn.orElse(null));
            if (mapping != null && usesSecondaryTable(mapping, constants)) {
                continue;
            }
            boolean primaryKey = annotation(field, "Id").isPresent()
                    || annotation(field, "EmbeddedId").isPresent();
            boolean generated =
                    annotation(field, "GeneratedValue").isPresent();
            for (VariableDeclarator variable : field.getVariables()) {
                ResolvedValue mappedName = mapping == null
                        ? ResolvedValue.unresolved("")
                        : annotationValue(
                        mapping,
                        "name",
                        "value",
                        constants);
                boolean nameResolved =
                        mappedName.resolved() && !mappedName.value().isBlank();
                Map<String, Object> result = new LinkedHashMap<>();
                result.put(
                        "name",
                        nameResolved
                                ? mappedName.value()
                                : variable.getNameAsString());
                result.put("nameResolved", nameResolved);
                result.put("javaType", variable.getType().asString());
                if (mapping != null) {
                    ResolvedValue columnDefinition = annotationValue(
                            mapping,
                            "columnDefinition",
                            "columnDefinition",
                            constants);
                    if (columnDefinition.resolved()
                            && !columnDefinition.value().isBlank()) {
                        result.put(
                                "columnDefinition",
                                columnDefinition.value());
                    }
                    Boolean nullable =
                            booleanAnnotationValue(mapping, "nullable");
                    if (nullable != null) {
                        result.put("nullable", nullable);
                    }
                }
                if (primaryKey) {
                    result.put("nullable", false);
                }
                result.put("primaryKey", primaryKey);
                result.put("generated", generated);
                columns.add(result);
            }
        }
        return List.copyOf(columns);
    }

    private static boolean usesPropertyAccess(
            ClassOrInterfaceDeclaration declaration) {
        boolean methodIdentifier = declaration.getMethods().stream()
                .anyMatch(method -> annotation(method, "Id").isPresent()
                        || annotation(method, "EmbeddedId").isPresent());
        return methodIdentifier || declaresAccess(declaration, "PROPERTY");
    }

    private static boolean declaresAccess(
            ClassOrInterfaceDeclaration declaration,
            String strategy) {
        return annotation(declaration, "Access")
                .flatMap(access -> annotationExpressions(access, "value")
                        .stream()
                        .findFirst())
                .map(Expression::toString)
                .map(JavaEventDataAstSupport::simpleName)
                .filter(strategy::equals)
                .isPresent();
    }

    private static boolean usesSecondaryTable(
            AnnotationExpr mapping,
            Map<String, String> constants) {
        Optional<Expression> declaredTable =
                annotationExpression(mapping, "table");
        if (declaredTable.isEmpty()) {
            return false;
        }
        ResolvedValue table =
                resolveConstant(declaredTable.get(), constants);
        return !table.resolved() || !table.value().isBlank();
    }

    private static boolean requiresJpaExpansion(FieldDeclaration field) {
        return Set.of("Embedded", "EmbeddedId", "Formula").stream()
                .anyMatch(name -> annotation(field, name).isPresent());
    }

    private static boolean collectionAssociation(FieldDeclaration field) {
        return Set.of("OneToMany", "ManyToMany", "ElementCollection").stream()
                .anyMatch(name -> annotation(field, name).isPresent());
    }

    private static boolean toOneAssociation(FieldDeclaration field) {
        return Set.of("OneToOne", "ManyToOne").stream()
                .anyMatch(name -> annotation(field, name).isPresent());
    }

    private static Boolean booleanAnnotationValue(
            AnnotationExpr annotation,
            String name) {
        return annotationExpression(annotation, name)
                .filter(Expression::isBooleanLiteralExpr)
                .map(expression -> expression
                        .asBooleanLiteralExpr()
                        .getValue())
                .orElse(null);
    }

    private void analyzeJpaRepositories(
            JavaAstExtractionContext ast,
            RepositoryAnalysisContext context,
            JavaAnalysisCollector facts) {
        IndexingFileInput file = ast.file();
        CompilationUnit unit = ast.unit();
        if (!imports(
                unit,
                "org.springframework.data.jpa.repository.JpaRepository")
                && !imports(
                unit,
                "org.springframework.data.repository.CrudRepository")) {
            return;
        }
        for (ClassOrInterfaceDeclaration declaration
                : unit.findAll(ClassOrInterfaceDeclaration.class)) {
            declaration.getExtendedTypes().stream()
                    .filter(type -> {
                        String simple = simpleName(type.getNameWithScope());
                        return simple.equals("JpaRepository")
                                || simple.equals("CrudRepository");
                    })
                    .findFirst()
                    .ifPresent(repositoryType -> {
                        String qualified =
                                qualifiedTypeName(unit, declaration);
                        String entityType = repositoryType.getTypeArguments()
                                .filter(arguments -> !arguments.isEmpty())
                                .map(arguments -> simpleName(
                                        arguments.get(0).asString()))
                                .orElse(null);
                        DatabaseTableMapping mapping = entityType == null
                                ? null
                                : context.entityTables().get(entityType);
                        AnalyzedEvidence repositoryEvidence = evidence(
                                file,
                                ast.line(declaration, true),
                                ast.line(declaration, false),
                                mapping == null ? 0.6 : 0.95,
                                "jpa-repository:" + qualified)
                                .withInputs(entityType == null ? List.of()
                                        : List.of(context.input(JavaEventDataFileAnalyzer.ENTITY, entityType)))
                                .withInputs(mapping == null ? List.of() : DatabaseTableFacts.primaryIdentity(context).inputs());
                        String symbolKey = RestAnalysisSupport.boundedKey(
                                "jpa-repository:",
                                qualified);
                        facts.addNode(new AnalyzedNode(
                                NodeType.CODE_SYMBOL,
                                symbolKey,
                                RestAnalysisSupport.displayName(qualified),
                                AnalysisJson.object(linkedAttributes(
                                        "kind", "JPA_REPOSITORY",
                                        "qualifiedName", qualified,
                                        "entityType", entityType,
                                        "tableResolved", mapping != null,
                                        "owningServiceId",
                                        file.serviceId().toString())),
                                repositoryEvidence));
                        if (mapping != null) {
                            AnalyzedNode table = addTableFacts(
                                    file,
                                    mapping,
                                    repositoryEvidence,
                                    context,
                                    facts);
                            addTableRelation(
                                    RelationType.READS_TABLE,
                                    symbolKey,
                                    table,
                                    "JPA_REPOSITORY",
                                    "CRUD_READ",
                                    repositoryEvidence,
                                    facts);
                            addTableRelation(
                                    RelationType.WRITES_TABLE,
                                    symbolKey,
                                    table,
                                    "JPA_REPOSITORY",
                                    "CRUD_WRITE",
                                    repositoryEvidence,
                                    facts);
                        }
                    });
        }
    }
}
