// El enlace de la tableta con el servicio de la fuerza del PC (fase 12, capa B; docs/09 G742 y G745; módulo 48,
// G703): el directo por WebSocket, la subida de la grabación entera y, desde la capa E (G769), los clips de cada serie
// y el borrado de la grabación en el PC, según `pc/fuerza/protocol.md`. Implementa el puerto `StrengthPcLink` de
// :domain y nada más: **no decide nada** —qué es un hueco, cuándo se reconecta, si hace falta subir o cuándo se borra
// son de los casos de uso— y dice qué contestó el PC.
//
// **El segundo y último módulo con INTERNET** (CLAUDE.md, regla 7), detrás de :qgen:remote: lo declara su manifiesto,
// y la política de red —solo `http` de la red local, `RemoteEndpoint.isLanHttp`— se aplica antes de cada petición y
// de cada conexión. Es biblioteca de Android y no motor por el permiso, que vive en un manifiesto.
//
// OkHttp es el único cliente de red de la fase (contrato §4.2): WebSocket y peticiones con un solo cliente. Su
// `okhttp-android` trae su propio INTERNET, que la guarda de :app admite solo junto a este módulo.

plugins {
    id("lectio.android.library")
    id("com.google.devtools.ksp")
    id("com.google.dagger.hilt.android")
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "app.lectio.data.strength.remote"
}

dependencies {
    // RemoteEndpoint: la política de red, que se mira antes de cada petición y de cada conexión.
    implementation(project(":core:model"))
    // El puerto que implementa (StrengthPcLink, LiveChannel y sus resultados) y la versión del protocolo que habla la
    // app (PcStatus.PROTOCOL), que vive allí una sola vez. Desde la capa D, también los eventos del detector (PcEvent),
    // en los tipos del motor (RepObservation, LoadReading), que llegan por el `api` de :domain hacia :engine:strength.
    implementation(project(":domain"))
    implementation(libs.okhttp)
    // Los mensajes del protocolo, en JSON, con los nombres exactos de protocol.md.
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    // Kotest y JUnit llegan con lectio.android.library. MockWebServer hace de PC: peticiones y WebSocket de verdad,
    // sobre un socket local, sin Robolectric. Sin coroutines-test a propósito: OkHttp corre en sus hilos, y sus plazos
    // son de verdad, no de un reloj virtual.
    testImplementation(libs.okhttp.mockwebserver)
}

// Las pruebas leen los ejemplos del protocolo que genera el lado del PC (`pc/fuerza/protocol/examples`: los JSON de
// cada mensaje y `sample.lfz`) y comparan con ellos lo que este módulo manda y entiende: es lo que impide que los dos
// lados del protocolo se separen. Gradle no los ve como entradas de la tarea de test, y sin declararlos un cambio solo
// en los ejemplos saldría de la caché sin volver a comprobarlos, también en el CI (como en domain/build.gradle.kts).
// La ruta llega por una propiedad del sistema: sin ella, o sin los ficheros, las pruebas fallan, nunca pasan en vacío.
val lfzExamples = rootDir.resolve("pc/fuerza/protocol/examples")
tasks.withType<Test>().configureEach {
    inputs
        .dir(lfzExamples)
        .withPropertyName("lfzExamples")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("lectio.lfzExamples", lfzExamples.absolutePath)
}
