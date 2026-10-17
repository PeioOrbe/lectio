// El dueño de strength.db y de los ajustes de la fuerza (fase 12, docs/03 §7, docs/09 G718): el repositorio de
// Room de las cinco tablas, sus traductores de entidad a registro —los únicos del proyecto—, lo que el volcado y la
// restauración le piden por el puerto StrengthBackup, y la actividad de la fuerza para la copia diaria. Desde la capa
// B, también la cámara frontal y la grabación local en LFZ1 (G741, G743), el emparejamiento con el PC (G748) y el
// estado de la tableta, y con la cámara el permiso CAMERA, que solo puede venir de aquí (su manifiesto). Desde la capa
// E (G769), lo que leen el registro y el panel, el borrado de la grabación y la lectura del color de un disco.

plugins {
    id("lectio.android.library")
    id("com.google.devtools.ksp")
    id("com.google.dagger.hilt.android")
}

android {
    namespace = "app.lectio.data.strength"
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:database"))
    // DataStoreStrengthSettings.create: el fichero de los ajustes de la fuerza (G702).
    implementation(project(":core:datastore"))
    implementation(project(":domain"))
    // El puerto StrengthBackup y la forma del volcado de la fuerza (StrengthExport). Va en este sentido y no al
    // revés: :data:export sabe cómo se da forma a los datos y este módulo de dónde salen, como :data:sessions.
    implementation(project(":data:export"))
    // `withTransaction`: la restauración de la fuerza va en una transacción que envuelve la de lectio.db (G711).
    implementation(libs.androidx.room.ktx)
    // CameraX (G743). El núcleo va como `api`: :feature:strength recibe de StrengthCameraController el
    // `SurfaceRequest` del encuadre y lo pinta con camera-compose. La implementación sobre Camera2 y el enlace al
    // ciclo de vida son cosa de este módulo.
    api(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    // ContextCompat (el hilo principal como ejecutor de CameraX) y LifecycleRegistry, el ciclo de vida propio de la
    // cámara, que llega con androidx.core.
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    testImplementation(libs.robolectric)
    testImplementation(libs.kotest.assertions.core)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
