import app.lectio.buildlogic.CheckPresentationTiming
import app.lectio.buildlogic.forbidAndroidDependencies
import app.lectio.buildlogic.forbidProjectDependencies
import app.lectio.buildlogic.intVersionOf
import app.lectio.buildlogic.lib

// Módulo de Kotlin puro: los nueve motores, :domain, :core:model y las herramientas de tools/.
// Aquí no entra Android, y no por convención de equipo sino por el tipo de plugin (docs/02 §2 y
// CLAUDE.md, regla 1). Los dos añadidos exclusivos de los motores —Kover al 85 % y
// checkPresentationTiming— cuelgan del `if` del final y no se aplican a los demás.

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlinx.kover")
    id("lectio.quality")
}

kotlin {
    jvmToolchain(intVersionOf("jvmToolchain"))
}

tasks.withType<Test>().configureEach {
    // Kotest corre sobre la plataforma de JUnit (docs/10 §155d).
    useJUnitPlatform()
    // Nada de aleatoriedad sin semilla (CLAUDE.md): todos los checkAll/forAll parten de la misma,
    // así un fallo de un test de propiedad se reproduce igual en local y en el CI.
    systemProperty("kotest.proptest.default.seed", "20260918")
}

// `./gradlew testDebugUnitTest` es el comando de "todos los tests unitarios" (CLAUDE.md), pero
// esa tarea solo existe en los módulos de Android. Con este alias también recorre los de JVM.
tasks.register("testDebugUnitTest") {
    group = "verification"
    description = "Alias de `test` en los módulos JVM, para que testDebugUnitTest los incluya."
    dependsOn("test")
}

dependencies {
    testImplementation(lib("kotest-runner-junit5"))
    testImplementation(lib("kotest-assertions-core"))
    testImplementation(lib("kotest-property"))
}

fun allowsQgenApi(modulePath: String): Boolean =
    modulePath == ":domain" || modulePath.startsWith(":qgen:") || modulePath.startsWith(":tools:")

forbidAndroidDependencies()

forbidProjectDependencies(
    prefixes = listOf(
        ":data",
        ":feature",
        ":qgen",
        ":app",
        ":core:database",
        ":core:datastore",
        ":core:designsystem",
        ":core:ui",
    ),
    reason = "un motor no conoce ni la persistencia ni la interfaz (docs/02 §2 y §6)",
    // :qgen:api es el contrato, no un generador: docs/02 §3 pone ahí `QuestionGenerator` y docs/06
    // §1 pone el `QuestionResolver` en :domain, que tiene que poder nombrarlo. :tools: entra por el
    // validador del corpus, que comprueba en un test que sus umbrales y los de `QuestionQualityGate`
    // siguen siendo los mismos números. Los generadores siguen prohibidos, y ningún :engine:* lo
    // necesita: por eso la excepción va por módulo y por ruta exacta.
    allow = if (allowsQgenApi(path)) listOf(":qgen:api") else emptyList(),
)

// Lo que sigue es solo de los motores, no de :domain ni de :core:model.
if (path.startsWith(":engine:")) {
    // docs/10 §154b: 85 % de cobertura en :engine:*, rompiendo el build.
    kover {
        reports {
            verify {
                rule {
                    minBound(85)
                }
            }
        }
    }

    // CLAUDE.md, regla 4, comprobada sin depender de la resolución de tipos de detekt.
    val checkPresentationTiming = tasks.register<CheckPresentationTiming>("checkPresentationTiming") {
        group = "verification"
        description = "Prohíbe delay, Thread.sleep y currentTimeMillis en el código del motor."
        sources.from(fileTree("src/main/kotlin") { include("**/*.kt") })
        marker.set(layout.buildDirectory.file("checks/presentation-timing.ok"))
    }
    tasks.named("check") { dependsOn(checkPresentationTiming) }
}
