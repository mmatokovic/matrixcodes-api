package dev.mmatokovic.matrixcodesapi

import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.core.importer.ImportOption
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses
import org.junit.jupiter.api.Test
import org.springframework.web.bind.annotation.RestController

class ArchitectureTests {
    private val applicationClasses =
        ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("dev.mmatokovic.matrixcodesapi")

    @Test
    fun controllerNamesMatchTheirRole() {
        classes()
            .that()
            .areAnnotatedWith(RestController::class.java)
            .should()
            .haveSimpleNameEndingWith("Controller")
            .check(applicationClasses)
    }

    @Test
    fun controllersDoNotAccessRepositoriesDirectly() {
        noClasses()
            .that()
            .areAnnotatedWith(RestController::class.java)
            .should()
            .dependOnClassesThat()
            .haveSimpleNameEndingWith("Repository")
            .check(applicationClasses)

        noClasses()
            .that()
            .areAnnotatedWith(RestController::class.java)
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage("org.springframework.data..", "io.r2dbc..", "org.postgresql..", "java.sql..")
            .check(applicationClasses)
    }

    @Test
    fun codecDoesNotDependOnPersistence() {
        noClasses()
            .that()
            .resideInAPackage("..codec..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage("..matrixcode..", "org.springframework.data..", "io.r2dbc..", "org.postgresql..", "java.sql..")
            .check(applicationClasses)
    }
}
