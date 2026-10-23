// Cableado y nada más: Application, MainActivity, NavHost y DI raíz (docs/02 §3).

plugins {
    id("lectio.android.application")
    id("com.google.devtools.ksp")
    id("com.google.dagger.hilt.android")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// La versión que va al móvil (docs/02 §7.2). Sube cada vez que se instala código nuevo —lo hace
// `scripts/movil/instalar.sh --nueva-version`, en un commit propio— y la etiqueta `movil-v<N>` dice de qué
// commit salió. Cada sesión guarda el número con que se abrió en `appVersionCode` (docs/03 §2.3), y es lo que
// separa después lo medido con un código de lo medido con otro: por eso no se reutiliza nunca. El 1 lo llevan
// todas las compilaciones hasta el 07-10-2026, también la de depuración de la fase 1 que se instaló en el móvil
// del usuario, así que un 1 no dice ni con qué código ni con qué compilación se midió.
val releaseNumber = 6

// La clave de publicación (docs/02 §7.1) vive fuera del repositorio: `scripts/movil/crear-clave.sh` la crea y
// anota su ruta en ~/.gradle/gradle.properties. La contraseña llega por LECTIO_SIGNING_PASSWORD, que pide
// instalar.sh, o por `lectio.signing.storePassword` si se eligió guardarla allí. Android solo actualiza una app
// con un APK firmado con la misma clave, y la única salida cuando no coincide es desinstalar, que borra los datos.
val signingStoreFile: String? = providers.gradleProperty("lectio.signing.storeFile").orNull
val signingPassword: String? = providers
    .environmentVariable("LECTIO_SIGNING_PASSWORD")
    .orElse(providers.gradleProperty("lectio.signing.storePassword"))
    .orNull
val signingAlias: String = providers.gradleProperty("lectio.signing.keyAlias").getOrElse("lectio")

android {
    namespace = "app.lectio.trainer"

    defaultConfig {
        applicationId = "app.lectio.trainer"
        versionCode = releaseNumber
        versionName = "0.$releaseNumber"
        manifestPlaceholders["appLabel"] = "@string/app_name"
    }

    signingConfigs {
        if (signingStoreFile != null && signingPassword != null) {
            create("release") {
                storeFile = file(signingStoreFile)
                storeType = "PKCS12"
                storePassword = signingPassword
                keyAlias = signingAlias
                // En PKCS12 la clave no tiene contraseña propia: es la del almacén.
                keyPassword = signingPassword
            }
        }
    }

    buildTypes {
        // Otra app, para que nunca choque con la del móvil. Con el mismo paquete, la de depuración (firmada con la
        // clave del PC) y la de publicación serían una app con dos firmas, y un «Run» de Android Studio con el móvil
        // conectado acabaría ofreciendo desinstalar la de publicación, que borra sus datos (docs/02 §7.3). Así
        // conviven con su propia base, y lo medido con una compilación depurable —más lenta en Compose— no cae en la
        // de verdad. Para que no se confundan en el mismo móvil, la de depuración se llama «Lectio dev» y deja su
        // copia diaria en Documents/Lectio-dev (MediaStoreDocumentsFolder.folderFor).
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-dev"
            manifestPlaceholders["appLabel"] = "Lectio dev"
        }
        release {
            // La minificación se afina al preparar la primera publicación; hoy solo
            // estorbaría a la lectura de trazas.
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
        }
    }
}

// Sin clave, `packageRelease` dejaría un `app-release-unsigned.apk` que Android no instala: se para aquí y dice
// qué falta. Solo el empaquetado: compilar la variante de publicación, y su `lintVitalRelease`, sigue funcionando
// sin la clave, y la de depuración se firma como siempre, con la clave de depuración del PC.
if (signingStoreFile == null || signingPassword == null) {
    val missing = if (signingStoreFile == null) {
        "la ruta de la clave (lectio.signing.storeFile en ~/.gradle/gradle.properties); " +
            "si Lectio no tiene clave todavía, la crea scripts/movil/crear-clave.sh"
    } else {
        "la contraseña de la clave (LECTIO_SIGNING_PASSWORD); scripts/movil/instalar.sh la pide"
    }
    val message = "La compilación de publicación se firma con la clave de Lectio y falta $missing."
    tasks.matching { it.name == "packageRelease" }.configureEach {
        doFirst { throw GradleException(message) }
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
    // Uno de los dos módulos con INTERNET (CLAUDE.md, regla 7; el otro, :data:strength-remote, más abajo): el
    // cliente del modelo que corre en el PC del usuario con Ollama (docs/10 §145–§148). Entra por su
    // `RemoteModelModule`, que provee `BookQuestionModel` al grafo, y por su manifiesto, que trae el permiso y
    // el texto en claro al fusionado; la app no lo nombra. Que los dos lleguen solo de esos dos módulos —y de
    // la biblioteca de red del de la fuerza— lo vigila NetworkPermissionOriginTest.
    implementation(project(":qgen:remote"))
    // Los extractores de la ingesta (docs/05 §2) entran en el grafo por su @IntoSet; la app no los nombra.
    implementation(project(":data:ingest-pdf"))
    implementation(project(":data:ingest-text"))
    implementation(project(":data:ingest-epub"))
    // La fuerza (fase 12): `strength.db`, sus ajustes y el puerto con que la exportación y la restauración la leen y
    // escriben entran en el grafo por su `StrengthDataModule`; la app no los nombra (docs/09 G775). Desde la capa B
    // trae también la cámara, y con ella CAMERA, que solo puede llegar de aquí (CameraPermissionOriginTest).
    implementation(project(":data:strength"))
    // El segundo módulo con INTERNET (fase 12, capa B; G802): el enlace con el servicio de la fuerza del PC, sobre
    // OkHttp. Entra por su módulo de Hilt, que pone `StrengthPcLink` en el grafo, y por su manifiesto, con el permiso
    // y el texto en claro; el de OkHttp (`okhttp-android`) trae otro INTERNET, que la guarda admite solo junto a este
    // módulo (NetworkPermissionOriginTest). La app no lo nombra.
    implementation(project(":data:strength-remote"))
    implementation(project(":tracking:api"))
    // El lector en páginas (fase 11), el módulo 45: sin él `LectioNavHost` no ve `BookReaderRoute` ni el destino
    // `BookReader` tiene pantalla. No trae permisos: su manifiesto solo declara el `<queries>` del diccionario
    // (G610), e INTERNET sigue llegando solo de :qgen:remote (NetworkPermissionOriginTest).
    implementation(project(":feature:bookreader"))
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
    // El módulo 49 (fase 12, capa B; provisional, G760): las cuatro pantallas de la fuerza, que registra
    // StrengthNavigation.kt; hasta la capa G, solo se llega a ellas en Lectio dev (G761).
    implementation(project(":feature:strength"))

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

// La guarda automática de la regla 7 (NetworkPermissionOriginTest) lee dos cosas que Gradle no ve como
// entradas de los tests de :app, y aquí se declaran a mano (la de CAMERA, CameraPermissionOriginTest, lee la
// primera con el mismo analizador, ManifestMergerReport):
//
//  - El **informe del fusionado de manifiestos**, que dice de qué módulo o biblioteca viene cada permiso y
//    cada atributo; el manifiesto fusionado solo dice qué hay. Lo escribe `process<Variante>MainManifest`
//    (su `reportFile`, en `outputs/logs/manifest-merger-<variante>-report.txt`), y de ahí la dependencia.
//    La ruta llega al test por una propiedad del sistema: sin ella el test falla, nunca pasa en vacío. Se
//    configura para cualquier variante con tests, aunque con AGP 9 solo la de depuración los tiene
//    (`android.onlyEnableUnitTestForTheTestedBuildType`): la guarda mira el informe de depuración, y el de
//    publicación sale de las mismas fuentes, sin `src/release` ni `src/debug` en ningún módulo.
//  - Las **fuentes de producción de todos los módulos**, donde busca quién abre conexiones. Sin
//    declararlas, un `import java.net.URL` sin usar en otro módulo no cambia ningún `.class` del classpath
//    de :app y el test saldría de la caché sin volver a mirarlas, también en el CI (el mismo motivo que
//    las cadenas de :core:i18n).
//
// El CI no cambia: ya ejecuta testDebugUnitTest.
val productionSources = fileTree(rootDir) {
    include("**/src/main/**/*.kt", "**/src/main/**/*.java")
    exclude("**/build/**", "**/.*/**")
}
// AppResourcesTest y BackupRulesTest leen del disco el manifiesto y los recursos de :app y las carpetas de
// idioma de :core:i18n. Sin declararlos, cambiar solo el icono, `locales_config.xml` o una regla de respaldo
// dejaba el test en la caché sin volver a mirarlos, por lo mismo que las fuentes de arriba.
val appResourceSources = fileTree(rootDir) {
    include("app/src/main/AndroidManifest.xml", "app/src/main/res/**", "core/i18n/src/main/res/**")
}
tasks.withType<Test>().configureEach {
    val variant = Regex("""test(\w+)UnitTest""").matchEntire(name)?.groupValues?.get(1) ?: return@configureEach
    val report = layout.buildDirectory.file(
        "outputs/logs/manifest-merger-${variant.replaceFirstChar { it.lowercase() }}-report.txt",
    )
    dependsOn("process${variant}MainManifest")
    inputs
        .file(report)
        .withPropertyName("manifestMergerReport")
        .withPathSensitivity(PathSensitivity.NONE)
    inputs
        .files(productionSources)
        .withPropertyName("productionSources")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    inputs
        .files(appResourceSources)
        .withPropertyName("appResourceSources")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("lectio.manifestMergerReport", report.get().asFile.absolutePath)
}
