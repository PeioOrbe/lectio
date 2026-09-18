// Casos de uso y puertos (interfaces de repositorio), en Kotlin puro. Quien los implementa
// es data/, que depende de aquí y no al revés (docs/02 §2).

plugins {
    id("lectio.jvm.engine")
}

dependencies {
    api(project(":core:model"))
    implementation(libs.kotlinx.coroutines.core)
}
