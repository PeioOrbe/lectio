// EPUB (docs/05 §2.2, G598) hacia el DocumentModel de :engine:ingest: un analizador propio y mínimo
// (docs/10 §66d) con ZIP, XmlPullParser para el contenedor, el paquete (OPF), el índice NCX y el
// encryption.xml, y Jsoup para el XHTML de los capítulos y el nav.xhtml. Implementa DocumentExtractor de
// :domain. Es el módulo 44 de docs/02 §3, que nace en la fase 11.
//
// Jsoup sabe abrir conexiones y aquí no se abre ninguna (regla 7): solo se analizan bytes que ya están en
// el ZIP. Lo vigila la guarda de fuentes de NetworkPermissionOriginTest (:app).
//
// Los fixtures de docs/05 §7 están en src/test/resources/fixtures/, cada uno con su .expected.txt y su
// .expected-styles.txt. Son de dominio público y los escribe FixtureGenerator (src/test) a partir de
// fixtures/source/, y solo cuando se pide, porque reescribe ficheros del repositorio:
//   ./gradlew :data:ingest-epub:testDebugUnitTest --tests '*FixtureGenerator*' -Plectio.regenerateFixtures

plugins {
    id("lectio.android.library")
    id("com.google.devtools.ksp")
    id("com.google.dagger.hilt.android")
}

android {
    namespace = "app.lectio.data.ingest.epub"
}

val fixturesDir: String = layout.projectDirectory.dir("src/test/resources/fixtures").asFile.absolutePath
val regenerateFixtures: Boolean = providers.gradleProperty("lectio.regenerateFixtures").isPresent

tasks.withType<Test>().configureEach {
    systemProperty("lectio.fixturesDir", fixturesDir)
    if (regenerateFixtures) systemProperty("lectio.regenerateFixtures", "true")
    // La misma semilla que los motores: nada de aleatoriedad sin semilla (CLAUDE.md).
    systemProperty("kotest.proptest.default.seed", "20260918")
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":domain"))
    implementation(libs.jsoup)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    // El XmlPullParser es el de Android: en los tests que lo tocan lo pone Robolectric.
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
