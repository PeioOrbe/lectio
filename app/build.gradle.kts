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
    // Los extractores de la ingesta (docs/05 §2) entran en el grafo por su @IntoSet; la app no los nombra.
    implementation(project(":data:ingest-pdf"))
    implementation(project(":data:ingest-text"))
    implementation(project(":tracking:api"))
    implementation(project(":feature:home"))
    implementation(project(":feature:comprehension"))
    implementation(project(":feature:drills"))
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
