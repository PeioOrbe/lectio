// TXT y Markdown (docs/05 §2.3) hacia el DocumentModel de :engine:ingest, y el texto que otras
// apps comparten con Lectio (§2.4, docs/10 §67b). TXT: detección de codificación (UTF-8 y, si el
// fichero no lo es, Windows-1252), saltos de línea y párrafos. Markdown: commonmark-java, sin
// bloques de código, tablas ni frontmatter, con los encabezados como títulos. Implementa
// DocumentExtractor.

plugins {
    id("lectio.android.library")
    id("com.google.devtools.ksp")
    id("com.google.dagger.hilt.android")
}

android {
    namespace = "app.lectio.data.ingest.text"
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":domain"))
    implementation(libs.commonmark)
    implementation(libs.commonmark.ext.gfm.tables)
    implementation(libs.commonmark.ext.yaml.front.matter)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    testImplementation(testFixtures(project(":engine:ingest")))
    // SpanishText: prosa española realista para las propiedades de los parsers y la decodificación
    testImplementation(testFixtures(project(":engine:tokenizer")))
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
