// Cableado y nada más: Application, MainActivity, NavHost y DI raíz (docs/02 §3).

plugins {
    id("lectio.android.application")
    id("com.google.devtools.ksp")
    id("com.google.dagger.hilt.android")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "app.lectio.trainer"

    defaultConfig {
        applicationId = "app.lectio.trainer"
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            // La minificación se afina al preparar la primera publicación; hoy solo
            // estorbaría a la lectura de trazas.
            isMinifyEnabled = false
        }
    }
}

dependencies {
    implementation(project(":core:designsystem"))
    implementation(project(":core:i18n"))
    implementation(project(":core:model"))
    implementation(project(":core:ui"))
    implementation(project(":core:database"))
    implementation(project(":core:datastore"))
    implementation(project(":domain"))
    implementation(project(":data:library"))
    implementation(project(":data:sessions"))
    implementation(project(":data:corpus"))
    // La copia diaria (docs/03 §5.2). La app no la nombra: la pide `RunDailyExport`, que se provee en
    // :data:sessions. Va declarada igual que los extractores de abajo porque el motivo es el mismo:
    // `DailyBackupModule` solo llega al grafo de Hilt si su módulo está en el classpath de compilación
    // de :app, y por `implementation` de :data:sessions no llega. Sin esto, el día que alguien inyecte
    // `RunDailyExport` —el trabajador periódico del grupo 3— :app no compila.
    implementation(project(":data:export"))
    // Los extractores de la ingesta (docs/05 §2) entran en el grafo por su @IntoSet; la app no los nombra.
    implementation(project(":data:ingest-pdf"))
    implementation(project(":data:ingest-text"))
    implementation(project(":tracking:api"))
    implementation(project(":feature:home"))
    implementation(project(":feature:comprehension"))
    implementation(project(":feature:drills"))
    // El módulo 42 (fase 8, capa D): sin él `LectioNavHost` no ve `ExperimentsRoute`, `SetupRoute` ni
    // `RunRoute`, y los tres destinos de docs/08 §2–§3.2 no se pueden registrar.
    implementation(project(":feature:experiments"))
    implementation(project(":feature:import"))
    implementation(project(":feature:library"))
    implementation(project(":feature:profile"))
    implementation(project(":feature:reader"))
    implementation(project(":feature:settings"))
    implementation(project(":feature:stats"))

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.androidx.datastore)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    // WorkManager se monta aquí: `LectioApplication` es `Configuration.Provider` y le da la
    // `HiltWorkerFactory` (de `androidx-hilt-work`), y deja puesto el trabajo periódico de la copia diaria.
    // Los trabajadores son de :data:sessions (docs/09 G294); aquí no se declara ningún procesador nuevo,
    // porque las fábricas asistidas se generan en el módulo donde está cada `@HiltWorker`.
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.hilt.work)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    // El grafo de la navegación de verdad, con sus rutas tipadas y sin Hilt: se arma y se recorre sin pintar
    // ninguna pantalla (LectioNavGraphTest, SessionNavigationTest). De aquí salen el runner de androidx.test
    // y `ApplicationProvider`. Robolectric es JUnit 4: corre en la plataforma de kotest con el motor vintage.
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.robolectric)
    testRuntimeOnly(libs.junit.vintage.engine)
}
