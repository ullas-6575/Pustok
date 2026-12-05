package com.example.EPustok;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.data.repository.Repository;
import org.springframework.stereotype.Controller;
import org.springframework.stereotype.Service;

/**
 * Module boundaries of the modular monolith. A module is a direct subpackage of com.example.EPustok. The rules and
 * their documented exceptions are described in architecture.md ("Module rules"); change both together.
 */
class ArchitectureTest {

    private static final String ROOT = "com.example.EPustok";
    private static JavaClasses classes;

    @BeforeAll static void importProductionClasses() {
        classes = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages(ROOT);
    }

    private static String module(String name) {
        return ROOT + "." + name + "..";
    }

    /** Guards against rules that pass only because nothing was imported. */
    @Test void everyModuleIsImported() {
        for (String name : new String[] {"identity", "market", "cart", "order", "payment", "chat", "notification"}) {
            assertTrue(classes.stream().anyMatch(c -> c.getPackageName().equals(ROOT + "." + name)), name);
        }
        // The repository rule needs the Spring Data types to resolve from the classpath.
        assertTrue(classes.get(ROOT + ".identity.UserRepository").isAssignableTo(Repository.class));
    }

    @Test void modulesHaveNoCycles() {
        slices().matching(ROOT + ".(*)..").should().beFreeOfCycles().check(classes);
    }

    @Test void modulesDoNotDependOnTheApplicationRootPackage() {
        noClasses().that().resideOutsideOfPackage(ROOT)
                .should().dependOnClassesThat().resideInAPackage(ROOT)
                .check(classes);
    }

    @Test void identityDependsOnNoOtherModule() {
        noClasses().that().resideInAPackage(module("identity"))
                .should().dependOnClassesThat().resideInAnyPackage(module("market"), module("cart"), module("order"),
                        module("payment"), module("chat"), module("notification"))
                .check(classes);
    }

    /** Observer: publishers must not know who listens. The demo seeder only waits for and reads notifications. */
    @Test void nothingDependsOnTheNotificationModule() {
        noClasses().that().resideOutsideOfPackages(module("notification"), module("demo"))
                .should().dependOnClassesThat().resideInAPackage(module("notification"))
                .check(classes);
    }

    /** Demo data sits on top of the application; production code must work without it. */
    @Test void nothingDependsOnTheDemoModule() {
        noClasses().that().resideOutsideOfPackage(module("demo"))
                .should().dependOnClassesThat().resideInAPackage(module("demo"))
                .check(classes);
    }

    @Test void paymentDependsOnlyOnIdentity() {
        noClasses().that().resideInAPackage(module("payment"))
                .should().dependOnClassesThat().resideInAnyPackage(module("market"), module("cart"), module("order"),
                        module("chat"))
                .check(classes);
    }

    @Test void marketDependsOnNoBuyingOrChatModule() {
        noClasses().that().resideInAPackage(module("market"))
                .should().dependOnClassesThat().resideInAnyPackage(module("cart"), module("order"), module("payment"),
                        module("chat"))
                .check(classes);
    }

    /**
     * A module uses only its own repositories. The four types listed here are the documented exceptions; adding a new
     * cross-module repository use fails this test.
     */
    @Test void crossModuleRepositoryUseIsLimitedToTheDocumentedExceptions() {
        DescribedPredicate<JavaClass> shared = DescribedPredicate.describe("a documented shared repository",
                c -> c.getName().startsWith(ROOT + ".identity.UserRepository")
                        || c.getName().equals(ROOT + ".market.Books")
                        || c.getName().equals(ROOT + ".market.Categories")
                        || c.getName().equals(ROOT + ".market.ResellListings"));
        for (String name : new String[] {"identity", "market", "cart", "order", "payment", "chat", "notification"}) {
            DescribedPredicate<JavaClass> foreignRepository = DescribedPredicate.describe(
                    "an undocumented repository of another module",
                    c -> c.isAssignableTo(Repository.class) && c.getPackageName().startsWith(ROOT + ".")
                            && !c.getPackageName().equals(ROOT + "." + name) && !shared.test(c));
            noClasses().that().resideInAPackage(module(name))
                    .should().dependOnClassesThat(foreignRepository)
                    .check(classes);
        }
    }

    /**
     * SQL and the EntityManager belong in services and repositories. CatalogController does build JPA Criteria
     * Specifications for its search filters; that is a documented exception, so only these two types are banned.
     */
    @Test void controllersDoNotTouchTheDatabaseDirectly() {
        noClasses().that().areAnnotatedWith(Controller.class).or().haveSimpleNameEndingWith("Controller")
                .should().dependOnClassesThat().haveFullyQualifiedName("org.springframework.jdbc.core.JdbcTemplate")
                .orShould().dependOnClassesThat().haveFullyQualifiedName("jakarta.persistence.EntityManager")
                .check(classes);
    }

    @Test void servicesDoNotDependOnControllers() {
        noClasses().that().areAnnotatedWith(Service.class)
                .should().dependOnClassesThat().haveSimpleNameEndingWith("Controller")
                .check(classes);
    }

    @Test void strategyImplementationsStayInTheModuleOfTheirInterface() {
        classes().that().implement(ROOT + ".payment.PaymentGateway")
                .should().resideInAPackage(module("payment"))
                .check(classes);
        classes().that().implement(ROOT + ".market.CommissionStrategy")
                .should().resideInAPackage(module("market"))
                .check(classes);
    }
}
