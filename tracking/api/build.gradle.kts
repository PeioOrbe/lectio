// Interfaz de la fuente de mirada (docs/08 §5.1). Se define en la fase 1 para no reescribir el
// lector en la fase 10; hasta entonces solo existe NoOpGazeSource.

plugins {
    id("lectio.jvm.engine")
}

dependencies {
    implementation(libs.kotlinx.coroutines.core)
}
