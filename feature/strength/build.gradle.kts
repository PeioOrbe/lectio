// La sección de la fuerza (fase 12, capa B; contrato de la capa B §6.1, G750): el módulo 49 (provisional, G703).
// Cuatro pantallas —Fuerza, Grabando, Sesión terminada y El PC— sobre los casos de uso de `:domain` y, en el proceso,
// lo que de una grabación no puede vivir en una pantalla (`StrengthRecordingHost`).
//
// Lo que estas pantallas no hacen, y es de diseño:
//  - **no cuentan nada en vivo ni enseñan un análisis**: en esta capa el PC solo recibe y guarda (§5.1), así que cada
//    sesión dice «sin analizar» y la pantalla de grabación dice que no hay recuento (CLAUDE.md regla 2, docs/00 P1);
//  - **no borran ninguna grabación** (§4.3): eso es de la capa E, con el registro definitivo;
//  - **no suben nada con la sección cerrada** (§4.4): sin WorkManager en esta capa.

plugins {
    id("lectio.android.feature")
}

android {
    namespace = "app.lectio.feature.strength"
}

dependencies {
    // El encuadre: `StrengthCameraController` vive en el proceso con su propio LifecycleOwner (§4.1) y da el
    // `SurfaceRequest` que pinta la pantalla; camera-core, donde está ese tipo, llega como `api` de este módulo.
    // Precedente: :feature:settings → :data:export. Lo nombra un solo fichero (`ControllerViewfinder.kt`); el resto
    // del módulo habla de `StrengthViewfinder`, que es de aquí.
    implementation(project(":data:strength"))
    // `CameraXViewfinder`, el encuadre de Compose sobre ese `SurfaceRequest`.
    implementation(libs.androidx.camera.compose)
    // `RequestPermission` para CAMERA, que se pide al entrar en la sección, y `LocalActivity` para la pantalla
    // encendida mientras se graba.
    implementation(libs.androidx.activity.compose)
}
