// La exportación de los datos: CSV, JSON y el paquete de investigación (docs/02 §3, docs/03 §5).
//
// No trae ninguna dependencia externa nueva: el CSV y el diccionario de variables son Kotlin puro,
// el JSON sale de kotlinx.serialization —que ya usa el corpus— y el .zip, de `java.util.zip`.

plugins {
    id("lectio.android.library")
    id("com.google.devtools.ksp")
    id("com.google.dagger.hilt.android")
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "app.lectio.data.export"
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":domain"))
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    testImplementation(libs.kotest.assertions.core)
    testImplementation(libs.kotlinx.coroutines.test)
    // Explícita aunque `testImplementation` herede de `implementation`: el test del paquete parsea
    // el `schema.json` que escribe, y así también comprueba que es JSON válido y no solo texto.
    testImplementation(libs.kotlinx.serialization.json)
}
