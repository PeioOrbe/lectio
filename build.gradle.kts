// Raíz del build: aquí no se compila nada. Los plugins se declaran sin aplicarlos para que
// estén en el classpath del build; quien los aplica son los convention plugins de
// build-logic/ (docs/02 §3).
//
// El plugin org.jetbrains.kotlin.android no aparece: desde AGP 9 el soporte de Kotlin es
// interno (android.builtInKotlin) y aplicarlo rompe la DSL nueva. Declarar kotlin-jvm con
// la versión 2.4.20 basta para que AGP use ese KGP en lugar del suyo.

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.hilt) apply false
    alias(libs.plugins.room) apply false
    alias(libs.plugins.protobuf) apply false
    alias(libs.plugins.detekt) apply false
    alias(libs.plugins.ktlint) apply false
    alias(libs.plugins.kover) apply false
    alias(libs.plugins.roborazzi) apply false
    alias(libs.plugins.android.junit5) apply false
}
