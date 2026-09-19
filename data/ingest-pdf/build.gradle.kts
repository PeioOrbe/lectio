// Extracción de PDF (docs/05 §2.1) con PdfBox-Android (docs/10 §59d): texto con coordenadas y
// fuente, página a página, hacia el DocumentModel de :engine:ingest. Implementa el puerto
// DocumentExtractor de :domain. Si PdfBox falla o pesa demasiado, el plan B es pdfium, y solo
// cambiaría este módulo.
//
// Los fixtures de docs/05 §7 están en src/test/resources/fixtures/, cada uno con su .expected.txt.

plugins {
    id("lectio.android.library")
    id("com.google.devtools.ksp")
    id("com.google.dagger.hilt.android")
}

android {
    namespace = "app.lectio.data.ingest.pdf"
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":domain"))
    implementation(libs.pdfbox.android)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    testImplementation(testFixtures(project(":engine:ingest")))
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
