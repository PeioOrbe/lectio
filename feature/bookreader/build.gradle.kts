// El lector cómodo (fase 11, G602–G613): un libro propio leído en páginas, a gusto y fuera de la medida
// (`ReadingMode.COMFORT`). El módulo 45. Aquí vive la página rica —los bloques del cuerpo con sus estilos,
// el corte en páginas y su dibujo— y, desde la capa D, la pantalla del lector con su sesión cómoda.
//
// No presenta al ritmo de un reloj, pero **mide**: el tiempo activo de cada página se cronometra con
// `System.nanoTime` (G585), así que lleva la guarda de la regla 4 (`checkPresentationTiming`, G613) como el
// lector de entrenamiento. Nada de `delay()`: lo que espera, espera con `debounce` de Flow.
//
// Ninguna dependencia nueva: Compose mide y dibuja la página (`TextMeasurer`) y el resto llega por
// `lectio.android.feature`.

plugins {
    id("lectio.android.feature")
}

android {
    namespace = "app.lectio.feature.bookreader"
}

dependencies {
    // prosa española para las propiedades de los bloques de la página rica (.claude/rules/tests.md)
    testImplementation(testFixtures(project(":engine:tokenizer")))
}
