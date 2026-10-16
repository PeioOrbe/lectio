// El dueño de strength.db y de los ajustes de la fuerza (fase 12, docs/03 §7, docs/09 G718): el repositorio de
// Room de las cinco tablas, sus traductores de entidad a registro —los únicos del proyecto—, lo que el volcado y la
// restauración le piden por el puerto StrengthBackup, y la actividad de la fuerza para la copia diaria. La cámara
// frontal y la grabación local llegan con la capa B, y con ellas el permiso CAMERA, que solo puede venir de aquí.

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
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    testImplementation(libs.robolectric)
    testImplementation(libs.kotest.assertions.core)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
