import app.lectio.buildlogic.registerPresentationTimingCheck

// Composables compartidos con estado. Lo que usan dos pantallas o más vive aquí, nunca en
// un :feature:* que otro tenga que importar (docs/02 §6).

plugins {
    id("lectio.android.compose")
}

android {
    namespace = "app.lectio.core.ui"
}

dependencies {
    // api: `ClaimKind` (el de las etiquetas de P2) aparece en la firma de `ClaimLabel`, así que
    // quien use el componente necesita ver el tipo.
    api(project(":core:designsystem"))
    implementation(project(":core:model"))
    implementation(project(":core:i18n"))
    // La tabla de niveles (docs/07 §6): `leverLabel` pone nombre a la palanca de cada nivel, y lo
    // enseñan el inicio y el perfil. Es Kotlin puro y no arrastra nada.
    implementation(project(":engine:adaptive"))
    // El bucle de fotograma de la presentación (docs/02 §2.3), que comparten el lector y los ejercicios:
    // `rememberShownItem` pregunta a un `PresentationClock` qué ítem toca, y `deviceContext` describe la
    // máquina con el `DeviceContext` de los puertos.
    implementation(project(":engine:scheduling"))
    implementation(project(":domain"))
    // La ventana mientras se presenta: la actividad, las barras y el modo de pantalla.
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    // Solo en los tests: el porcentaje de `extractionQualityPercent` se comprueba contra el umbral
    // del aviso (`QualityConfig.DEFAULT_LOW_THRESHOLD`), que es el número que no puede duplicarse.
    testImplementation(project(":engine:ingest"))
    // El bucle de fotograma se prueba con el reloj de Compose a mano (`ShownItemTest`): Robolectric y
    // la actividad vacía que lanza createComposeRule, solo en debug, que es donde corren los tests.
    testImplementation(libs.robolectric)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}

// El bucle de fotograma está aquí: la misma guarda de la regla 4 que el lector y los motores
// (CLAUDE.md). Sobre el módulo entero y no solo sobre su paquete `presentation`: lo que se mueva de
// paquete —o lo que llegue midiendo tiempos— seguía pasando, y aquí no hay nada que necesite un reloj
// de pared (el que hace falta se inyecta).
registerPresentationTimingCheck(what = "el código de :core:ui")
