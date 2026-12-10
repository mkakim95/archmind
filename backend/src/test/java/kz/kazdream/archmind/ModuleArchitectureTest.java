package kz.kazdream.archmind;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import com.tngtech.archunit.library.dependencies.SliceAssignment;
import com.tngtech.archunit.library.dependencies.SliceIdentifier;
import com.tngtech.archunit.library.dependencies.SlicesRuleDefinition;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Guards the modular boundaries of the monolith. Each rule is repository,
 * language, and business-domain agnostic: it reasons only about the generic
 * package layout {@code <root>.<module>.<layer>}.
 */
class ModuleArchitectureTest {

    private static final String ROOT = "kz.kazdream.archmind";

    private static final String INFRASTRUCTURE = "infrastructure";

    /** Capability-specific analyzer areas that the generic pipeline must not reach into. */
    private static final String[] CAPABILITY_PACKAGES = {
        ROOT + ".analysis..", ROOT + ".capability.."
    };

    private static JavaClasses productionClasses;

    @BeforeAll
    static void importProductionClasses() {
        productionClasses = new ClassFileImporter()
                .withImportOption(new ImportOption.DoNotIncludeTests())
                .withImportOption(new ImportOption.DoNotIncludeJars())
                .importPackages(ROOT);
    }

    @Test
    void topLevelModulesAreFreeOfCycles() {
        ArchRule rule = SlicesRuleDefinition.slices()
                .assignedFrom(topLevelModules())
                .should()
                .beFreeOfCycles();

        rule.check(productionClasses);
    }

    @Test
    void modulesDoNotReachIntoAnotherModuleInfrastructure() {
        ArchRule rule = noClasses()
                .should(dependOnInfrastructureOfAnotherModule())
                .as("no module should depend on the infrastructure package of another module");

        rule.check(productionClasses);
    }

    @Test
    void domainModelIsFreeOfFrameworkAndDatabaseDetails() {
        ArchRule rule = noClasses()
                .that()
                .resideInAPackage("..domain..")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage("org.springframework..", "java.sql..", "javax.sql..", "org.postgresql..")
                .as("domain packages should not depend on Spring or JDBC drivers");

        rule.check(productionClasses);
    }

    @Test
    void genericPipelineDoesNotDependOnCapabilitySpecificAnalyzers() {
        ArchRule rule = noClasses()
                .that()
                .resideOutsideOfPackages(CAPABILITY_PACKAGES)
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage(CAPABILITY_PACKAGES)
                .as("only analyzer packages should depend on capability-specific analysis code");

        rule.check(productionClasses);
    }

    private static SliceAssignment topLevelModules() {
        return new SliceAssignment() {

            @Override
            public SliceIdentifier getIdentifierOf(JavaClass javaClass) {
                String module = moduleOf(javaClass);
                return module == null ? SliceIdentifier.ignore() : SliceIdentifier.of(module);
            }

            @Override
            public String getDescription() {
                return "top level modules of " + ROOT;
            }
        };
    }

    private static ArchCondition<JavaClass> dependOnInfrastructureOfAnotherModule() {
        return new ArchCondition<>("depend on the infrastructure of another module") {

            @Override
            public void check(JavaClass item, ConditionEvents events) {
                String origin = moduleOf(item);
                if (origin == null) {
                    return;
                }
                for (Dependency dependency : item.getDirectDependenciesFromSelf()) {
                    JavaClass target = dependency.getTargetClass().getBaseComponentType();
                    String targetModule = moduleOf(target);
                    if (targetModule == null
                            || targetModule.equals(origin)
                            || !isModuleInfrastructure(target)) {
                        continue;
                    }
                    events.add(SimpleConditionEvent.satisfied(item, dependency.getDescription()));
                }
            }
        };
    }

    /** Top level module owning the class, or {@code null} for classes directly under the root. */
    private static String moduleOf(JavaClass javaClass) {
        String packageName = javaClass.getPackageName();
        if (!packageName.startsWith(ROOT + ".")) {
            return null;
        }
        String relative = packageName.substring(ROOT.length() + 1);
        int separator = relative.indexOf('.');
        return separator < 0 ? relative : relative.substring(0, separator);
    }

    /**
     * True for {@code <root>.<module>.infrastructure..}. The root technical package
     * {@code <root>.infrastructure} is a module in its own right, not a module layer.
     */
    private static boolean isModuleInfrastructure(JavaClass javaClass) {
        String module = moduleOf(javaClass);
        if (module == null) {
            return false;
        }
        String layerPrefix = ROOT + "." + module + "." + INFRASTRUCTURE;
        String packageName = javaClass.getPackageName();
        return packageName.equals(layerPrefix) || packageName.startsWith(layerPrefix + ".");
    }
}
