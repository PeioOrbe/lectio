// Ingesta de texto (docs/05 §1 y §3): el modelo intermedio común a todos los formatos, la cadena de
// limpiadores, la composición del texto final, el corte en trozos de entrenamiento (§5) y la
// métrica de calidad de la extracción (§7). Kotlin puro: los extractores que leen PDF, TXT y
// Markdown viven en :data:ingest-*, y todos entregan aquí un DocumentModel.
//
// No estaba en el árbol de docs/02 §3, que ponía la cadena dentro de :data:ingest-pdf: la
// comparten el PDF, el TXT, el Markdown y el EPUB (fase 9), y como motor queda sin Android y con
// Kover al 85 % (decidido al abrir la fase 2, 19-09-2026).
//
// Los testFixtures llevan documentos de prueba (una página de libro con sus medidas) que usan los
// tests de cada limpiador y los de :data:ingest-*.

plugins {
    id("lectio.jvm.engine")
    `java-test-fixtures`
}

dependencies {
    api(project(":engine:tokenizer"))
    testImplementation(testFixtures(project(":engine:tokenizer")))
    testFixturesApi(project(":engine:tokenizer"))
}
