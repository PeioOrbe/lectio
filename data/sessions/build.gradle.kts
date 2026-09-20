// Sesiones, bloques, muestras de timing y eventos (docs/03 §2.3 y §2.4) sobre Room: las muestras
// en timing.db, lo demás en lectio.db. Implementa el puerto SessionRepository de :domain.

plugins {
    id("lectio.android.library")
    id("com.google.devtools.ksp")
    id("com.google.dagger.hilt.android")
}

android {
    namespace = "app.lectio.data.sessions"
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:database"))
    implementation(project(":domain"))
    // Fase 3: la política de docs/06 §1 se monta aquí, que es donde está el grafo de Hilt. El
    // remoto y el del dispositivo no entran: son de otra fase, y no estar en el grafo es lo que
    // mantiene la regla 7 (INTERNET solo en :qgen:remote) sin tener que vigilarla.
    implementation(project(":qgen:local"))
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    testImplementation(libs.robolectric)
    testImplementation(libs.kotest.assertions.core)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
