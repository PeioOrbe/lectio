// La medición posterior a la lectura entera (docs/02 §2.2 y §4): desde la fase 5 el módulo cubre
// las tres pantallas que cierran una sesión y ninguna de las cuales es lectura. El cuestionario de
// comprensión (docs/07 §5, docs/06), la fatiga (docs/07 §7.3) y el resumen con «Qué cambia»
// (docs/07 §7.4), que es donde el adaptativo explica su ajuste.
//
// La regla 2 de CLAUDE.md se decide aquí: son las pantallas que pueden enseñar un WPM con su
// comprensión al lado, y las que dicen «sin medir» cuando no la hay.

plugins {
    id("lectio.android.feature")
}

android {
    namespace = "app.lectio.feature.comprehension"
}

dependencies {
    // BackHandler: salir de la fatiga sin guardar pregunta antes (docs/07 §7.3).
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
}
