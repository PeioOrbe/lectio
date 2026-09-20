// Las pantallas de comprensión (docs/07 §5, docs/06): responder el cuestionario de un bloque y ver
// la corrección con los tres números de docs/10 §123.
//
// La regla 2 de CLAUDE.md se decide aquí: esta es la pantalla que puede enseñar un WPM con su
// comprensión al lado, y la que dice «sin medir» cuando no la hay.

plugins {
    id("lectio.android.feature")
}

android {
    namespace = "app.lectio.feature.comprehension"
}

dependencies {
    implementation(libs.androidx.core.ktx)
}
