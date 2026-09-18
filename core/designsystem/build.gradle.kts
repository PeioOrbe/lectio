// Tema, color, tipografía y componentes base (docs/07 §1).

plugins {
    id("lectio.android.compose")
}

android {
    namespace = "app.lectio.core.designsystem"
}

dependencies {
    // la paleta del lector: la congela cada sesión, así que vive en Kotlin puro
    api(project(":core:model"))
}
