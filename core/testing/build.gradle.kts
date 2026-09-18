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
}
