package com.marianna.gateway;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaCodeUnit;
import com.tngtech.archunit.core.domain.TryCatchBlock;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;

@AnalyzeClasses(packages = "com.marianna.gateway", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    private static final String DATABASE_ERRORS_BELONG_TO_THE_ADAPTER =
            "database errors are classified in the persistence adapter; see #19, where a service answered every"
                    + " integrity violation as a duplicate payment";

    @ArchTest
    static final ArchRule domainMustNotDependOnPersistence = noClasses()
            .that()
            .resideInAPackage("..domain..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage("jakarta.persistence..", "..entity..", "..repository..", "..adapter..")
            .because("Domain must be framework-free");

    @ArchTest
    static final ArchRule servicesMustNotDependOnControllers = noClasses()
            .that()
            .resideInAPackage("..service..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("..controller..")
            .because("Services must not depend on the web layer");

    @ArchTest
    static final ArchRule controllersMustNotTouchRepositoriesDirectly = noClasses()
            .that()
            .resideInAPackage("..controller..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage("..repository..", "..adapter..")
            .because("Controllers access data only through services");

    @ArchTest
    static final ArchRule coreMustNotDependOnSpringDao = noClasses()
            .that()
            .resideInAnyPackage("..domain..", "..service..", "..port..")
            .should()
            .dependOnClassesThat()
            .resideInAPackage("org.springframework.dao..")
            .because(DATABASE_ERRORS_BELONG_TO_THE_ADAPTER);

    // The rule above doesn't see a catch clause whose exception is never used: ArchUnit doesn't count caught types as
    // dependencies.
    @ArchTest
    static final ArchRule coreMustNotCatchSpringDaoExceptions = noClasses()
            .that()
            .resideInAnyPackage("..domain..", "..service..", "..port..")
            .should(catchExceptionsIn("org.springframework.dao.."))
            .because(DATABASE_ERRORS_BELONG_TO_THE_ADAPTER);

    private static ArchCondition<JavaClass> catchExceptionsIn(String packageIdentifier) {
        DescribedPredicate<JavaClass> inPackage = JavaClass.Predicates.resideInAPackage(packageIdentifier);
        return new ArchCondition<>("catch exceptions in '" + packageIdentifier + "'") {
            @Override
            public void check(JavaClass javaClass, ConditionEvents events) {
                for (JavaCodeUnit method : javaClass.getCodeUnits()) {
                    for (TryCatchBlock block : method.getTryCatchBlocks()) {
                        block.getCaughtThrowables().stream()
                                .filter(inPackage)
                                .map(caught -> "Class <%s>, method <%s> catches <%s> in the try block at %s"
                                        .formatted(
                                                javaClass.getName(),
                                                method.getName(),
                                                caught.getName(),
                                                block.getSourceCodeLocation()))
                                .forEach(message -> events.add(SimpleConditionEvent.satisfied(block, message)));
                    }
                }
            }
        };
    }
}
