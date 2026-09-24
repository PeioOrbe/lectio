// Simulador del adaptativo (docs/04 §6.5, docs/02 §2.1): lectores sintéticos con curva psicométrica
// conocida, respuestas binomiales por ítem y deriva del techo; el motor real de :engine:adaptive en
// lazo cerrado durante 200 sesiones; y los tres criterios de aceptación —converge, no oscila, sigue
// la deriva— operacionalizados y medidos. Bloquean (docs/10 §159a): `SimulatorAcceptanceTest` lleva
// cada par lector × criterio como un test con el umbral del documento y corre en el CI por el alias
// `testDebugUnitTest`. Hoy defiende los pares que se cumplen —(a) y (b) en la estrecha, (b) en la
// ancha—, que rompen el build si dejan de cumplirse; los otros seis van con `enabled = false` y con
// lo que se midió. El 23-09-2026 se decidió (docs/10 §159) que el algoritmo entre con esos tres
// pares y que los criterios no se reescriban para que pasen: los seis se reactivan si un cambio del
// motor los cumple, y las salidas que docs/04 §6.5 deja abiertas —otro diseño de lecturas o de
// preguntas— son las que podrían hacerlo.
//
// Usa lectio.jvm.engine, el plugin de los módulos de Kotlin puro. Kover al 85 % y
// checkPresentationTiming cuelgan de un `if (path.startsWith(":engine:"))` y aquí no se aplican:
// lo que se vigila es el motor, y su cobertura la mide :engine:adaptive.

plugins {
    id("lectio.jvm.engine")
}

dependencies {
    // El motor que se valida: AdaptiveController, AdaptiveState, PsychometricFit y los niveles.
    implementation(project(":engine:adaptive"))
    // SessionConfigSnapshot y UserPreferences, para congelar la sesión por defecto (objetivo 0,85 y
    // los umbrales de docs/03 §3), y TextGenre para el informe de niveles.
    implementation(project(":core:model"))
    // corrected(raw, k): el lector sintético corrige por azar con la misma función que la medida,
    // no con otra igual.
    implementation(project(":engine:metrics"))
}

// El atajo del día a día: imprime el informe con los tres criterios y el de niveles. NO cuelga de
// `check`: lo que entra en el CI es SimulatorAcceptanceTest, que mide lo mismo sobre las mismas
// semillas y defiende los pares lector × criterio que se cumplen (arriba).
//
//   ./gradlew simulate
//   ./gradlew simulate -Popts="--csv build/simulacion.csv"
//   ./gradlew simulate -Popts="--rejilla"
//   ./gradlew simulate -Popts="--ventana 20 --vida-media 12 --semillas 20"
//   ./gradlew simulate -Popts="--explorar si --sondear-racha no --sesiones-racha 1 --umbral-subida 0.83"
//   ./gradlew simulate -Popts="--cambio 3 --cambio-minimo 5 --cambio-prior previo --cambio-peso 30"
tasks.register<JavaExec>("simulate") {
    group = "verification"
    description = "Simula lectores sintéticos contra el adaptativo y mide los criterios de docs/04 §6.5."
    mainClass.set("app.lectio.tools.simulator.MainKt")
    classpath = sourceSets["main"].runtimeClasspath
    // Las rutas del CSV se escriben desde la raíz del repositorio.
    workingDir = rootDir
    // El informe va en español y se lee en una consola de Windows. org.gradle.jvmargs fija el
    // encoding del demonio, no el de esta JVM, que se lanza aparte.
    jvmArgs("-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8")
    val extra = providers.gradleProperty("opts").getOrElse("").split(" ").filter { it.isNotEmpty() }
    args(extra)
    // Un criterio que no se cumple no es un fallo de build cuando se ejecuta a mano: el código de
    // salida lo dice y el informe explica cuál.
    isIgnoreExitValue = true
}
