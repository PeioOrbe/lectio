// Importar texto (docs/05, docs/08 §8): pegarlo o compartirlo desde otra app (§2.4) y, desde la
// fase 2, elegir un fichero (PDF, TXT, Markdown), escoger sus páginas y revisar la limpieza (§4).
// Los extractores viven en :data:ingest-*; esta pantalla solo ve los casos de uso de :domain.

plugins {
    id("lectio.android.feature")
}

android {
    namespace = "app.lectio.feature.importer"
}

dependencies {
    // el selector de ficheros del sistema (OpenDocument) y el botón atrás del editor
    implementation(libs.androidx.activity.compose)

    // prosa española para las propiedades de la vista previa (.claude/rules/tests.md)
    testImplementation(testFixtures(project(":engine:tokenizer")))
}
