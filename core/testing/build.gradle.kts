// Reglas, dobles y datos de prueba compartidos entre módulos.

plugins {
    id("lectio.android.library")
}

android {
    namespace = "app.lectio.core.testing"
}

dependencies {
    implementation(project(":core:model"))
    implementation(libs.kotlinx.coroutines.test)
    // las opciones de comparación de las capturas, comunes a todos los :feature:*
    api(libs.roborazzi)
}
