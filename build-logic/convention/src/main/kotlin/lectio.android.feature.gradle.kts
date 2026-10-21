import app.lectio.buildlogic.forbidProjectDependencies
import app.lectio.buildlogic.lib
import app.lectio.buildlogic.registerPresentationTimingCheck

// Módulo de pantalla: Compose, Hilt y capturas de Roborazzi (docs/10 §156b). La estructura
// interna —Route, Screen sin estado, ViewModel, UiState e Intents— está en docs/02 §3.1.

plugins {
    id("lectio.android.compose")
    id("com.google.devtools.ksp")
    id("com.google.dagger.hilt.android")
    id("io.github.takahirom.roborazzi")
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:designsystem"))
    implementation(project(":core:ui"))
    implementation(project(":core:i18n"))
    implementation(project(":domain"))

    implementation(lib("androidx-lifecycle-runtime-compose"))
    implementation(lib("androidx-lifecycle-viewmodel-compose"))
    implementation(lib("androidx-navigation-compose"))
    implementation(lib("androidx-hilt-navigation-compose"))

    implementation(lib("hilt-android"))
    ksp(lib("hilt-compiler"))

    // La actividad vacía que createComposeRule lanza bajo Robolectric; solo en debug, que es donde
    // corren los tests.
    debugImplementation(lib("androidx-compose-ui-test-manifest"))

    testImplementation(project(":core:testing"))
    testImplementation(lib("robolectric"))
    testImplementation(lib("roborazzi"))
    testImplementation(lib("roborazzi-compose"))
    testImplementation(lib("roborazzi-junit-rule"))
    testImplementation(lib("turbine"))
    testImplementation(lib("kotlinx-coroutines-test"))
}

forbidProjectDependencies(
    prefixes = listOf(":feature"),
    reason = "ningún :feature:* depende de otro :feature:*; lo común sube a :core:ui o baja a :domain (docs/02 §6)",
)

// Donde se presenta y donde se mide: el lector, los ejercicios (fase 6), el cuestionario, que
// cronometra cada respuesta con `System.nanoTime`, y el lector cómodo (fase 11, G613), que cronometra el
// tiempo activo de cada página. La misma verificación que en los motores (CLAUDE.md, regla 4). El bucle
// de fotograma que comparten vive en :core:ui, que la lleva en su build.gradle.kts. El resto de
// pantallas no presenta ni mide: no la registran, y la guarda no afirma nada de ellas.
if (path in setOf(":feature:reader", ":feature:drills", ":feature:comprehension", ":feature:bookreader")) {
    registerPresentationTimingCheck("el código de $path")
}
