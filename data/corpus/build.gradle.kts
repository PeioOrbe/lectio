// El corpus curado, empaquetado en `assets` y cargado al arrancar (docs/02 §3, docs/06 §2).
//
// Los ochenta y cinco ficheros de `src/main/assets/corpus` —los doce del MVP, los trece de divulgación
// sacados de Wikipedia, div-006 a div-018 (docs/09 G932), los diez de informática, redes y
// ciberseguridad, div-019 a div-028 (G935), y los cincuenta de la oleada 3, div-029 a div-078 (G936)— son **los borradores** de
// `docs/corpus/borradores`: todavía sin la firma de la revisión humana, así que entran como
// calidad B y sirven para entrenar y no para una línea base (docs/06 §2.4). Cuando A5 los firme,
// se copian los de `docs/corpus/aceptados` y cada uno sube a A por su `reviewedBy` y su
// `textSha256`, sin tocar una línea de código.

plugins {
    id("lectio.android.library")
    id("com.google.devtools.ksp")
    id("com.google.dagger.hilt.android")
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "app.lectio.data.corpus"
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":domain"))
    // La calidad de cada conjunto y la traducción del fichero: es lo único que sabe leerlo.
    implementation(project(":qgen:curated"))
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    testImplementation(libs.robolectric)
    testImplementation(libs.kotest.assertions.core)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
