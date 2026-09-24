package app.lectio.tools.simulator

import app.lectio.core.model.TextGenre
import app.lectio.engine.adaptive.LevelProgression
import app.lectio.engine.adaptive.LevelSession
import app.lectio.engine.adaptive.LevelTable
import kotlin.math.pow

/**
 * El informe secundario, sin criterio: cuántas sesiones tarda cada nivel de docs/07 §6 si el lector
 * lee a la velocidad que le fija el adaptativo. Es el choque de diseño que la fase 5 prometió medir:
 * el adaptativo apunta al 85 % bruto y el desbloqueo pide sesiones **≥ 85 %**, y con seis ítems
 * «≥ 85 %» es 6 de 6, que a la velocidad sostenible sale con probabilidad `0,85⁶ ≈ 0,38`.
 *
 * Se recorre con [LevelProgression], el mismo que usará la app, sobre la comprensión bruta de las
 * sesiones de una realización estable; el desbloqueo es acumulado dentro del nivel (decisión de la
 * fase 5). Lo que el simulador no tiene se supone a favor del lector: los géneros alternan entre
 * dos (el nivel 6 pide dos distintos) y la prueba de transferencia del nivel 7, que es de la fase 8,
 * se da por superada. Y el lector es el mismo en todos los niveles: cada nivel cambia una palanca
 * de presentación y el lector sintético no la ve, así que lo que se mide es el criterio de
 * desbloqueo, no la dificultad de la palanca.
 */
object LevelWalk {

    /**
     * Sesiones gastadas en cada nivel con criterio (del 1 al 8), en orden; `null` si la realización
     * se acaba antes de desbloquearlo.
     */
    fun sessionsPerLevel(
        comprehensionsRaw: List<Double>,
        table: LevelTable = LevelTable(),
    ): List<Int?> {
        val progression = LevelProgression(table)
        val levelsWithCriterion = table.levels.count { it.criterion != null }
        val result = MutableList<Int?>(levelsWithCriterion) { null }
        var level = 1
        val sessions = mutableListOf<LevelSession>()
        for ((index, raw) in comprehensionsRaw.withIndex()) {
            if (level > levelsWithCriterion) break
            sessions += LevelSession(raw, GENRES[index % GENRES.size])
            val verdict = progression.evaluate(level, sessions, transferTestPassed = true)
            if (verdict.unlockNext) {
                result[level - 1] = sessions.size
                level++
                sessions.clear()
            }
        }
        return result
    }

    /**
     * Por nivel, la **mediana inferior** de sesiones sobre las realizaciones —con un número par,
     * el menor de los dos centrales y no su media como en [Criteria.median]: las sesiones son
     * enteras y las que no desbloquearon el nivel cuentan como infinito, con el que no hay media
     * que hacer—. Si más de la mitad no llegó, la mediana es `null` y el informe dice «no se alcanza».
     */
    fun medians(walks: List<List<Int?>>): List<LevelMedian> {
        require(walks.isNotEmpty()) { "sin realizaciones no hay medianas" }
        val levels = walks.first().size
        return List(levels) { i ->
            val values = walks.map { it[i] }
            val reached = values.count { it != null }
            val sorted = values.map { it ?: Int.MAX_VALUE }.sorted()
            val median = sorted[(sorted.size - 1) / 2].takeIf { it != Int.MAX_VALUE }
            LevelMedian(level = i + 1, medianSessions = median, reached = reached, total = values.size)
        }
    }

    /** Dos géneros que alternan sesión a sesión: el nivel 6 pide dos distintos. */
    private val GENRES = listOf(TextGenre.NARRATIVA_SENCILLA, TextGenre.DIVULGACION)
}

/** La mediana de sesiones de un nivel y cuántas realizaciones lo desbloquearon. */
data class LevelMedian(
    val level: Int,
    val medianSessions: Int?,
    val reached: Int,
    val total: Int,
)

/** El bloque de niveles del informe: el choque de diseño con su cifra y la tabla de medianas. */
object LevelReport {

    fun render(evaluation: Evaluation): String = buildString {
        val table = LevelTable()
        val items = evaluation.sim.items
        val target = evaluation.sim.snapshot.comprehensionTarget
        val pctTarget = Fmt.pct(target, 0)
        val perfect = Fmt.n(target.pow(items), PROBABILITY_DIGITS)
        val convergeBy = evaluation.criteria.convergeBy
        appendLine(
            "Niveles (docs/07 §6), sin criterio: mediana inferior de sesiones por nivel leyendo a la velocidad que " +
                "fija el adaptativo, desbloqueo acumulado, géneros alternos y la prueba de transferencia del nivel 7 " +
                "dada por superada.",
        )
        appendLine(
            "  El choque de diseño: el adaptativo apunta al $pctTarget bruto y el desbloqueo pide sesiones " +
                "≥ $pctTarget; con $items ítems, ≥ $pctTarget es $items/$items, que a la sostenible sale con " +
                "probabilidad ${Fmt.n(target, 2)}^$items = $perfect.",
        )
        val shares = THRESHOLDS.joinToString(" · ") { "≥ ${Fmt.pct(it, 0)}: ${Fmt.pct(evaluation.shareAtLeast(it))}" }
        appendLine("  Observado desde la sesión $convergeBy, sesiones con comprensión $shares")
        val baseline = Fmt.pct(evaluation.sim.baselineFraction, 0)
        val inRegime = evaluation.levelMediansInRegime.joinToString(" / ") {
            it.medianSessions?.toString() ?: "no llega"
        }
        appendLine(
            "  La tabla recorre desde la sesión 1, como un usuario: arranca en su línea base (el $baseline de la " +
                "sostenible verdadera, 🟦) y sube, y los primeros niveles se gastan en esa subida, leyendo por " +
                "debajo de la sostenible, donde el $items/$items sale más a menudo que $perfect. En régimen " +
                "(recorriendo desde la $convergeBy), medianas por nivel: $inRegime · suma " +
                "${sumText(evaluation.levelMediansInRegime)}.",
        )
        val profileHeaders = evaluation.profiles.joinToString(" ") { Fmt.pad(it.id, MEDIAN_WIDTH) }
        appendLine(
            "  ${Fmt.pad("nivel", LEVEL_WIDTH)} ${Fmt.pad("criterio", CRITERION_WIDTH)} " +
                "${Fmt.pad("todos", MEDIAN_WIDTH)} $profileHeaders",
        )
        evaluation.levelMedians.forEach { m ->
            val criterion = table[m.level].criterion
            val text = criterion?.let { "${it.sessions} sesiones ≥ ${Fmt.pct(it.minComprehensionRaw, 0)}" }
                ?: "sin final"
            val byProfile = evaluation.profiles.joinToString(" ") { profile ->
                Fmt.pad(medianText(evaluation.levelMediansByProfile.getValue(profile)[m.level - 1]), MEDIAN_WIDTH)
            }
            appendLine(
                "  ${Fmt.pad(m.level.toString(), LEVEL_WIDTH)} ${Fmt.pad(text, CRITERION_WIDTH)} " +
                    "${Fmt.pad(medianText(m), MEDIAN_WIDTH)} $byProfile",
            )
        }
        appendLine("  Suma de medianas hasta el nivel 9, desde la sesión 1: ${sumText(evaluation.levelMedians)}")
    }

    private fun sumText(medians: List<LevelMedian>): String {
        val reachedAll = medians.all { it.medianSessions != null }
        return if (reachedAll) {
            "${medians.sumOf { it.medianSessions ?: 0 }} sesiones"
        } else {
            "no se alcanza en la mitad de las realizaciones"
        }
    }

    private fun medianText(m: LevelMedian): String {
        val median = m.medianSessions ?: return "no llega (${m.reached}/${m.total})"
        return "$median (${m.reached}/${m.total})"
    }

    /** Los tres umbrales de desbloqueo de docs/07 §6. */
    private val THRESHOLDS = listOf(0.85, 0.82, 0.80)
    private const val PROBABILITY_DIGITS = 3
    private const val LEVEL_WIDTH = 5
    private const val CRITERION_WIDTH = 18
    private const val MEDIAN_WIDTH = 14
}
