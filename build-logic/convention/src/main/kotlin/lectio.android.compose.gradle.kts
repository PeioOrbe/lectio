import app.lectio.buildlogic.lib

// Biblioteca de Android con Compose: el sistema de diseño, los composables compartidos y,
// a través de lectio.android.feature, cada pantalla.

plugins {
    id("lectio.android.library")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    buildFeatures {
        compose = true
    }
}

dependencies {
    // api y no implementation: quien use el sistema de diseño necesita ver los tipos de
    // Compose que aparecen en sus firmas (Color, TextStyle, ColorScheme).
    api(platform(lib("androidx-compose-bom")))
    api(lib("androidx-compose-ui"))
    api(lib("androidx-compose-ui-graphics"))
    api(lib("androidx-compose-ui-tooling-preview"))
    api(lib("androidx-compose-material3"))
    debugImplementation(lib("androidx-compose-ui-tooling"))

    testImplementation(platform(lib("androidx-compose-bom")))
    testImplementation(lib("androidx-compose-ui-test-junit4"))
}
