package app.lectio.feature.bookreader

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.maps.shouldContainKey
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import java.io.File

/**
 * **El lector cómodo no tiene camino a nada que mida, entrene o presente** (fase 11, G576–G578, G587 y G606;
 * capas-cd §7 con el ajuste 11). Leer en páginas es leer a gusto: no pide velocidad al adaptativo, no lo ajusta, no
 * guarda bloques de RSVP, no programa sondas de retención, no abre sesiones con plan, no toma la puerta de la
 * presentación —la que para la cola del PC mientras se presenta— y no toma el refresco alto ni los efectos de la
 * ventana del RSVP. Lo que lo garantiza no es un filtro que alguien tenga que acordarse de poner, sino **que el código
 * del módulo no los nombre**: sin nombrarlos no los puede llamar. Por eso este test lee `src/main` del módulo, como
 * `BookQuizIsolationTest` lee los DAO.
 *
 * Lo prohibido son los siete nombres de capas-cd §7 ([FORBIDDEN]) y **todo identificador que empiece por uno de
 * ellos** —`ScheduleRetentionOnClose` es `ScheduleRetention` por otra puerta—, más dos que llegan a lo mismo con otro
 * nombre ([SAME_DOOR]): el barrido que aplica `ApplySessionOutcome` y el cierre de bloque de un paso con plan.
 *
 * **Lo que no cubre**, dicho para que nadie lo dé por cubierto:
 *  - **No mira los comentarios**: un KDoc que explica que el lector cómodo **no** toma la puerta de la presentación
 *    la tiene que poder nombrar. Lo que se lee es el código con los comentarios quitados.
 *  - **Busca nombres, no llamadas**: lo que llegue a esas piezas a través de otra con otro nombre —un caso de uso
 *    de `:domain` que las use por dentro— no se ve aquí. Lo que el lector usa de `:domain` lo vigilan sus propias
 *    pruebas: `ComfortSessionsTest`, `ComfortSessionGatesTest` y `ComfortReadingGatesTest`.
 *  - Solo `src/main`: las pruebas pueden nombrar lo que quieran, y este fichero lo hace.
 */
class BookReaderIsolationTest : StringSpec({

    "el código del lector cómodo no nombra nada que mida, entrene o presente" {
        val sources = mainSources()
        withClue("se leyó el código del módulo: sin él, la guarda pasaría en vacío") {
            sources shouldContainKey VIEW_MODEL
            sources shouldContainKey RUNNER
        }
        withClue("la guarda lee código y no solo comentarios: el lector conduce la máquina y la tanda del dominio") {
            withoutComments(sources.getValue(VIEW_MODEL)) shouldContain "ComfortSessions"
            withoutComments(sources.getValue(RUNNER)) shouldContain "ComfortTracker.step("
            withoutComments(sources.getValue(RUNNER)) shouldContain "sitting.apply("
        }

        violationsOf(sources).shouldBeEmpty()
    }

    "nombrar cualquiera de ellos en el código del módulo la pone en rojo" {
        val sources = mainSources()
        (FORBIDDEN + SAME_DOOR).forEach { name ->
            withClue("importar $name") {
                val imported = sources.getValue(VIEW_MODEL) + "\nimport app.lectio.domain.$name\n"
                violationsOf(sources + (VIEW_MODEL to imported)) shouldContain "$VIEW_MODEL nombra $name"
            }
        }
    }

    "las formas de nombrarlos que no son un import también la ponen en rojo" {
        val mutants = listOf(
            "un parámetro del constructor" to "class X(private val gate: PresentationGate)",
            "un nombre calificado entero" to "val x = app.lectio.domain.SuggestedStart::class",
            "un import con alias" to "import app.lectio.domain.RecordBlock as Fragment",
            "un efecto de ventana del RSVP" to "    PresentationWindowEffects(windows, gate)",
            "el mismo caso de uso por otra puerta" to "    private val schedule: ScheduleRetentionOnClose,",
            "en otro fichero del módulo, nuevo" to "fun start(s: StartTrainingSession) = Unit",
        )
        mutants.forEach { (description, line) ->
            withClue(description) {
                val file = if (description.startsWith("en otro fichero")) "Nuevo.kt" else RUNNER
                val mutant = mainSources().let { it + (file to it[file].orEmpty() + "\n" + line + "\n") }
                violationsOf(mutant) shouldHaveSize 1
            }
        }
    }

    "un comentario que los nombra no cuenta, y un nombre que solo los contiene por dentro tampoco" {
        val allowed = listOf(
            "// el lector cómodo no toma la PresentationGate (G587)",
            "/** No llama a ApplySessionOutcome: leer en páginas no ajusta el adaptativo. */",
            "val x = 1 // ni RecordBlock ni ScheduleRetention",
            "val comfortSuggestedStartless = 0",
            "val presentation = ComfortPresentation(comfort, marginDp)",
            "ReadingWindowEffects(keepScreenOn = held)",
        )
        allowed.forEach { line ->
            withClue(line) { violationsOf(mapOf("x.kt" to line)).shouldBeEmpty() }
        }
        withClue("un bloque de comentario de varias líneas tampoco") {
            val block = listOf("/*", " * StartTrainingSession", " */", "val x = 1").joinToString("\n")
            violationsOf(mapOf("x.kt" to block)).shouldBeEmpty()
        }
        withClue("pero el código de la línea siguiente sí") {
            val block = listOf("/* nota */", "val x: SuggestedStart? = null").joinToString("\n")
            violationsOf(mapOf("x.kt" to block)) shouldBe listOf("x.kt nombra SuggestedStart")
        }
    }
})

/**
 * Los nombres que capas-cd §7 prohíbe en el lector cómodo (ajuste 11): el arranque sugerido y el ajuste del
 * adaptativo, la puerta de la presentación y los efectos de ventana del RSVP, el cierre de un bloque de RSVP, las
 * sondas de retención y las sesiones con plan.
 */
private val FORBIDDEN = listOf(
    "SuggestedStart",
    "ApplySessionOutcome",
    "PresentationGate",
    "PresentationWindowEffects",
    "RecordBlock",
    "ScheduleRetention",
    "StartTrainingSession",
)

/**
 * La misma puerta con otro nombre: el barrido que aplica `ApplySessionOutcome` a lo pendiente y el cierre de bloque de
 * un paso con plan, que es `RecordBlock` para las sesiones con plan.
 */
private val SAME_DOOR = listOf(
    "ApplyPendingOutcomes",
    "RecordStepBlock",
)

/** Un identificador que empieza por uno de los prohibidos; el primer grupo es el prohibido. */
private val NAMED = Regex("""\b(${(FORBIDDEN + SAME_DOOR).joinToString("|")})\w*""")

private const val MODULE = "feature/bookreader/src/main"
private const val VIEW_MODEL = "BookReaderViewModel.kt"
private const val RUNNER = "ComfortRunner.kt"

/** Cada nombre prohibido en el código de [sources] (por fichero, sin comentarios), como «fichero nombra X». */
private fun violationsOf(sources: Map<String, String>): List<String> = sources.flatMap { (file, text) ->
    NAMED.findAll(withoutComments(text)).map { "$file nombra ${it.groupValues[1]}" }.distinct().toList()
}

/** [source] sin comentarios de bloque ni de línea. */
private fun withoutComments(source: String): String = source
    .replace(BLOCK_COMMENT, " ")
    .replace(LINE_COMMENT, " ")

private val BLOCK_COMMENT = Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL)
private val LINE_COMMENT = Regex("""//[^\n]*""")

/**
 * Todo el código de producción del módulo (`src/main`, Kotlin), por el nombre del fichero; dos ficheros con el mismo
 * nombre en paquetes distintos se distinguen por su ruta relativa.
 */
private fun mainSources(): Map<String, String> {
    var dir = File("").absoluteFile
    while (!File(dir, "settings.gradle.kts").isFile) {
        dir = dir.parentFile ?: error("no se encontró settings.gradle.kts desde ${File("").absolutePath}")
    }
    val root = File(dir, MODULE)
    check(root.isDirectory) { "no está $MODULE" }
    val files = root.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
    val repeated = files.groupBy { it.name }.filterValues { it.size > 1 }.keys
    return files.associate { file ->
        val name = if (file.name in repeated) file.relativeTo(root).invariantSeparatorsPath else file.name
        name to file.readText()
    }
}
