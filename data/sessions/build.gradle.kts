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
    // La marca de la última copia diaria (docs/03 §5.1 punto 2) vive en un DataStore propio, y este
    // módulo es el que reúne sus dos mitades: la marca y «hubo actividad», que se lee de lectio.db.
    implementation(project(":core:datastore"))
    // Solo para que el compilador pueda leer la clase del almacén de la marca, cuyo constructor nombra
    // un `DataStore<…>`. Aquí no se usa ninguno: la fábrica devuelve ya el puerto de :domain. Va
    // declarada igual que en :app, que es la convención del proyecto para esta biblioteca.
    implementation(libs.androidx.datastore)
    // Los escritores del paquete y del volcado. Van al revés de lo que parece: :data:export sabe
    // CÓMO se da forma a los datos y este módulo, DE DÓNDE salen, que es donde están los traductores
    // de entidad a registro. Duplicarlos allí sería la forma más segura de que las dos copias se
    // separaran sin que nadie lo notara.
    implementation(project(":data:export"))
    // Solo por los dos traductores de `text` y `text_segment`, que el volcado de copia de
    // seguridad necesita y que no se duplican aquí (docs/03 §5).
    implementation(project(":data:library"))
    // Fase 3: la política de docs/06 §1 se monta aquí, que es donde está el grafo de Hilt. Ni el
    // remoto ni el del dispositivo entran en el resolutor (docs/10 §145). El modelo del PC de la
    // fase 9 sí está en el grafo, pero entra por :app, con el `RemoteModelModule` de :qgen:remote, y
    // este módulo solo ve su puerto `BookQuestionModel`, de :qgen:api, que le llega por :domain: no
    // depende de :qgen:remote, el único módulo con INTERNET (regla 7). Que el permiso no venga de
    // otro sitio ya no se vigila a mano: lo comprueba NetworkPermissionOriginTest, en :app.
    implementation(project(":qgen:local"))
    // `withTransaction`: la restauración cruza once DAO y tiene que ir en una sola transacción,
    // y `@Transaction` solo alcanza a los métodos de su propio DAO. room-ktx es `implementation`
    // en :core:database, así que no llega por transitividad.
    implementation(libs.androidx.room.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    // La cola de las sondas de retención, el trabajo periódico de la copia diaria y, desde la fase 9,
    // la cola del modelo del PC (docs/09 G294: los trabajadores viven aquí, sin módulo nuevo).
    // `androidx.work` solo llega hasta este módulo y :app: :domain lo ve como los puertos
    // `RetentionScheduler` y `SummaryQueueScheduler` (regla 1).
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.hilt.work)
    // `@HiltWorker` necesita **dos** procesadores: el de Dagger, arriba, y éste, que genera la fábrica
    // asistida del trabajador y su entrada en el mapa que lee `HiltWorkerFactory`. Con uno solo compila y
    // el trabajo falla al instanciarse en tiempo de ejecución.
    ksp(libs.androidx.hilt.compiler)

    testImplementation(libs.robolectric)
    testImplementation(libs.kotest.assertions.core)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    // El trabajador se prueba de verdad: `TestListenableWorkerBuilder` le da sus `WorkerParameters`
    // reales y devuelve su `Result`, y `WorkManagerTestInitHelper` deja mirar la cola de verdad.
    testImplementation(libs.androidx.work.testing)
    // La fuerza (fase 12) entra en los tests del viaje entero por su puerto de verdad, `RoomStrengthBackup` sobre
    // una `strength.db` en memoria: lo que hay que probar aquí es que la transacción de la fuerza envuelve la de la
    // lectura (docs/09 G768), y un doble no tiene transacción que deshacer. Solo en los tests: el módulo de la app no
    // depende de :data:strength, le llega el puerto por Hilt.
    testImplementation(project(":data:strength"))
}
