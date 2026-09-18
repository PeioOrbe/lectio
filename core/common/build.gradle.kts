// Utilidades compartidas: envoltorios de resultado, despachadores y extensiones.

plugins {
    id("lectio.android.library")
}

android {
    namespace = "app.lectio.core.common"
}

dependencies {
    implementation(libs.kotlinx.coroutines.android)
}
