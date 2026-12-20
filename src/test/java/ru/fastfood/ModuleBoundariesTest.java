package ru.fastfood;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

@AnalyzeClasses(packages = "ru.fastfood", importOptions = ImportOption.DoNotIncludeTests.class)
class ModuleBoundariesTest {
    @ArchTest
    static final ArchRule purchasingUsesInventoryApi = noClasses().that().resideInAPackage("..purchasing..")
            .should().dependOnClassesThat().resideInAPackage("..inventory");

    @ArchTest
    static final ArchRule inventoryDoesNotUsePurchasing = noClasses().that().resideInAPackage("..inventory..")
            .should().dependOnClassesThat().resideInAPackage("..purchasing..");

    @ArchTest
    static final ArchRule analyticsUsesOnlyOrdersApi = noClasses().that().resideInAPackage("..analytics..")
            .should().dependOnClassesThat().resideInAPackage("..orders");

    @ArchTest
    static final ArchRule ordersDoNotDependOnAnalytics = noClasses().that().resideInAPackage("..orders..")
            .should().dependOnClassesThat().resideInAPackage("..analytics..");
}
