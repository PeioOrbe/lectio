// Extracción de PDF (docs/05 §2.1) con PdfBox-Android (docs/10 §59d): texto con coordenadas y
// fuente, página a página, hacia el DocumentModel de :engine:ingest. Implementa el puerto
// DocumentExtractor de :domain. Si PdfBox falla o pesa demasiado, el plan B es pdfium, y solo
// cambiaría este módulo.
//
// Los fixtures de docs/05 §7 están en src/test/resources/fixtures/, cada uno con su .expected.txt.
// Son sintéticos: los escribe FixtureGenerator (src/test) a partir de fixtures/source/, y solo
// cuando se pide, porque reescribe ficheros del repositorio:
//   ./gradlew :data:ingest-pdf:testDebugUnitTest --tests '*FixtureGenerator*' -Plectio.regenerateFixtures

plugins {
    id("lectio.android.library")
    id("com.google.devtools.ksp")
    id("com.google.dagger.hilt.android")
}

android {
    namespace = "app.lectio.data.ingest.pdf"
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
    implementation(libs.pdfbox.android) {
        // BouncyCastle (bcprov 8,9 MB, bcpkix 1,0, bcutil 0,7) solo lo usa PdfBox para el cifrado de
        // clave pública y las firmas, que aquí no se leen. Los tres cifrados de contraseña que se
        // encuentran en la práctica —RC4 de 128, AES de 128 y AES de 256— se descifran con javax.crypto
        // y java.security de la plataforma: lo comprueba EncryptedPdfTest, que es lo que permite quitarlo.
        exclude(group = "org.bouncycastle")
    }
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    testImplementation(testFixtures(project(":engine:ingest")))
    // SpanishText: prosa española realista para los tests de propiedad.
    testImplementation(testFixtures(project(":engine:tokenizer")))
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
