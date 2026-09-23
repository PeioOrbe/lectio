// Los ejercicios independientes del texto y el calentamiento (docs/07 §4, §4.1 y §5; docs/04 §8): la
// lista de los ocho con su nivel, la pasada de uno —introducción, ensayos, respuesta y resumen— y el
// calentamiento visual. El motor es `:engine:drills`, que llega por `:domain` (api), como los demás.
//
// Aquí se presenta y se mide: la guarda de la regla 4 (`checkPresentationTiming` y detekt) cubre este
// módulo, y los ensayos pasan por el bucle de fotograma de `:core:ui`. Ningún umbral sale en WPM
// (regla 2): el ritmo de las columnas va en milisegundos por salto.

plugins {
    id("lectio.android.feature")
}

android {
    namespace = "app.lectio.feature.drills"
}

dependencies {
    // BackHandler: salir a mitad de una pasada pregunta antes (docs/fase-6-diseno.md §4).
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
}
