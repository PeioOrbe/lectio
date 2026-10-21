package app.lectio.trainer.navigation

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain

/**
 * **Cada destino lo pinta la pantalla de su módulo `:feature:*`, y no una de relleno de `:app`.**
 *
 * Es la guarda del fallo que encontró la prueba en el emulador de la fase 6: `PendingContracts.kt`, un
 * puente de cuatro pantallas de relleno que la oleada 3 dejó en este mismo paquete, ocupaba `HomeRoute`,
 * `TrainRoute`, `ReaderRoute` y `ConventionalRoute` porque `LectioNavHost.kt` no las importaba, y las
 * funciones del propio paquete ganan la resolución. Nada de la fase 6 era alcanzable en la app y el CI
 * pasaba entero: ningún test recorría la navegación con los módulos de verdad.
 *
 * Dos comprobaciones, cada una de un lado del fallo:
 * 1. Lo compilado de la navegación **nombra** la función de cada módulo. Si se quita el import y una del
 *    paquete la ocupa, la referencia desaparece y esto falla, aunque el fuente se lea igual.
 * 2. El paquete de la navegación **no declara ninguna pantalla** `*Route`. Si vuelve un puente, esto falla
 *    aunque los imports sigan puestos.
 *
 * Y una tercera que ata la lista a Destinations.kt: cada ruta tipada está aquí con su módulo, o en
 * [WITHOUT_MODULE], que son los destinos cuya pantalla todavía no existe. Un destino nuevo no compila este
 * test hasta que se diga cuál de las dos cosas es.
 */
class NavHostWiringTest : StringSpec({
    "lo compilado de la navegación nombra la pantalla de cada módulo, y no otra" {
        SCREENS.forEach { screen ->
            withClue("${screen.destination} lo pinta ${screen.function} de ${screen.owner}") {
                NavigationClasspath.allBytesAsText shouldContain screen.owner.replace('.', '/')
                NavigationClasspath.allBytesAsText shouldContain screen.function
            }
        }
    }

    "las funciones que se nombran existen en su módulo: si una se mueve, la lista se pone al día" {
        SCREENS.forEach { screen ->
            val owner = Class.forName(screen.owner, false, javaClass.classLoader)
            withClue("${screen.function} ya no está en ${screen.owner}") {
                owner.declaredMethods.map { it.name } shouldContain screen.function
            }
        }
    }

    "el paquete de la navegación no declara ninguna pantalla: una de relleno volvería a ocupar la del módulo" {
        val screens = NavigationClasspath.topLevelClasses.flatMap { clazz ->
            clazz.declaredMethods
                .filter { it.name.endsWith(ROUTE_SUFFIX) }
                .map { "${clazz.simpleName}.${it.name}" }
        }
        withClue("una función así, sin importar la del módulo, la ocupa: es lo que hacía PendingContracts.kt") {
            screens.shouldBeEmpty()
        }
    }

    "cada ruta tipada de Destinations.kt tiene su módulo, o está dicho que todavía no lo tiene" {
        val declared = NavigationClasspath.routeClasses.map { it.simpleName }.toSortedSet()
        declared shouldBe (SCREENS.map { it.destination } + WITHOUT_MODULE).toSortedSet()
    }
})

/** Un destino y la función del módulo que lo pinta: [owner] es la clase donde el compilador la dejó. */
private data class Screen(
    val destination: String,
    val owner: String,
    val function: String,
)

/**
 * Qué módulo pinta cada destino (docs/02 §4). Es el contrato que la navegación tiene que cumplir, escrito
 * a mano a propósito: la lista dice qué se espera, y lo compilado dice qué hay.
 */
private val SCREENS = listOf(
    Screen("Home", "app.lectio.feature.home.HomeRouteKt", "HomeRoute"),
    Screen("Import", "app.lectio.feature.importer.PasteTextRouteKt", "PasteTextRoute"),
    Screen("ImportFile", "app.lectio.feature.importer.ImportFileRouteKt", "ImportFileRoute"),
    Screen("Library", "app.lectio.feature.library.LibraryRouteKt", "LibraryRoute"),
    Screen("TextDetail", "app.lectio.feature.library.TextDetailRouteKt", "TextDetailRoute"),
    Screen("Reader", "app.lectio.feature.reader.ReaderRouteKt", "ReaderRoute"),
    Screen("Conventional", "app.lectio.feature.reader.conventional.ConventionalRouteKt", "ConventionalRoute"),
    Screen("Calibration", "app.lectio.feature.reader.ReaderRouteKt", "CalibrationRoute"),
    Screen("Comprehension", "app.lectio.feature.comprehension.ComprehensionRouteKt", "ComprehensionRoute"),
    Screen("Fatigue", "app.lectio.feature.comprehension.FatigueRouteKt", "FatigueRoute"),
    Screen("Adjustment", "app.lectio.feature.comprehension.AdjustmentRouteKt", "AdjustmentRoute"),
    // la sonda de retención diferida (fase 7): vive en el mismo módulo que el cuestionario, y es una
    // pantalla aparte porque lo que escribe no es lo que escribe el cuestionario (G311)
    Screen("RetentionProbe", "app.lectio.feature.comprehension.RetentionProbeRouteKt", "RetentionProbeRoute"),
    // el cuestionario del libro (fase 9): en el mismo módulo, sin uno nuevo, porque reutiliza las tarjetas de
    // pregunta, la corrección y el recorte de la evidencia; y es otra pantalla porque no es una medida y no
    // escribe en ninguna sesión
    Screen("BookQuiz", "app.lectio.feature.comprehension.BookQuizRouteKt", "BookQuizRoute"),
    // el lector en páginas (fase 11), en :feature:bookreader, el módulo 45: no es una condición de lectura ni
    // una medida, así que no vive en :feature:reader, y su aislamiento lo vigila BookReaderIsolationTest
    Screen("BookReader", "app.lectio.feature.bookreader.BookReaderRouteKt", "BookReaderRoute"),
    Screen("Settings", "app.lectio.feature.settings.SettingsRouteKt", "SettingsRoute"),
    Screen("Stats", "app.lectio.feature.stats.StatsRouteKt", "StatsRoute"),
    Screen("Profile", "app.lectio.feature.profile.ProfileRouteKt", "ProfileRoute"),
    // los cuatro que estrenó la fase 6, más «Entrenar» y el inicio, que el puente ocupaba
    Screen("Train", "app.lectio.feature.profile.TrainRouteKt", "TrainRoute"),
    Screen("TrainingSession", "app.lectio.feature.profile.session.TrainingSessionRouteKt", "TrainingSessionRoute"),
    Screen("Drills", "app.lectio.feature.drills.DrillsRouteKt", "DrillsRoute"),
    Screen("DrillRun", "app.lectio.feature.drills.run.DrillRunRouteKt", "DrillRunRoute"),
    Screen("Warmup", "app.lectio.feature.drills.warmup.WarmupRouteKt", "WarmupRoute"),
    // los tres de la fase 8 (docs/08 §2–§3.2), en :feature:experiments, el módulo 42. Son tres y no los
    // cuatro de docs/02 §4: el informe de un experimento a medias es su progreso, así que `ExperimentRun`
    // y `ExperimentReport` son la misma pantalla (docs/09 §15).
    Screen("Experiments", "app.lectio.feature.experiments.ExperimentsRouteKt", "ExperimentsRoute"),
    Screen("ExperimentSetup", "app.lectio.feature.experiments.SetupRouteKt", "SetupRoute"),
    Screen("ExperimentRun", "app.lectio.feature.experiments.RunRouteKt", "RunRoute"),
    // los cuatro de la fuerza (fase 12, capa B), en :feature:strength, el módulo 49 (provisional, G760); los
    // registra StrengthNavigation.kt dentro de `lectioGraph`
    Screen("Strength", "app.lectio.feature.strength.StrengthRouteKt", "StrengthRoute"),
    Screen("StrengthRecording", "app.lectio.feature.strength.RecordingRouteKt", "RecordingRoute"),
    Screen("StrengthStopped", "app.lectio.feature.strength.StoppedRouteKt", "StoppedRoute"),
    Screen("StrengthPairing", "app.lectio.feature.strength.PairingRouteKt", "PairingRoute"),
    // y los cuatro de lo que queda de una sesión (capa E, G825), en el mismo módulo: el panel no va a :feature:stats,
    // que la fase 11 rehace (G763)
    Screen("StrengthSessions", "app.lectio.feature.strength.SessionsRouteKt", "SessionsRoute"),
    Screen("StrengthSessionLog", "app.lectio.feature.strength.SessionLogRouteKt", "SessionLogRoute"),
    Screen("StrengthPanel", "app.lectio.feature.strength.StrengthPanelRouteKt", "StrengthPanelRoute"),
    Screen("StrengthDiscs", "app.lectio.feature.strength.DiscsRouteKt", "DiscsRoute"),
)

/**
 * Los destinos que todavía no tienen módulo y enseñarían la pantalla vacía de `LectioNavHost`.
 *
 * **Está vacía desde la fase 8**, y con ella se fue la propia pantalla vacía: `Experiments` era el último
 * que la usaba. Un destino nuevo que se declare antes que su pantalla vuelve a necesitar las dos cosas.
 */
private val WITHOUT_MODULE = emptyList<String>()

private const val ROUTE_SUFFIX = "Route"
