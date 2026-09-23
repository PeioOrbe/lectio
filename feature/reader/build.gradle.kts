// El lector (docs/07 §2): RSVP con y sin ORP en la fase 1. Es donde se presenta y se mide, así que
// lleva la misma guarda de temporización que los motores (CLAUDE.md, regla 4) y el test de
// captura que comprueba que el ancla cae siempre en el mismo píxel (docs/04 §3.3). El bucle de
// fotograma y la ventana mientras se presenta los comparte con los ejercicios desde :core:ui.

plugins {
    id("lectio.android.feature")
}

android {
    namespace = "app.lectio.feature.reader"
}

dependencies {
    implementation(project(":tracking:api"))
    implementation(libs.androidx.activity.compose)
}
