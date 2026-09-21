package app.lectio.feature.comprehension

import app.lectio.core.model.FatigueReportRecord
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionRecord

/*
 * Lo que el resumen enseña de la sesión debajo de los tres números (docs/07 §7.4): los retrocesos
 * por cada 100 palabras y la fatiga que se declaró. Como en `AdjustmentTexts.kt`, las palabras son
 * datos —qué cadena y con qué argumentos— para que lo que se dice se pruebe en la JVM.
 */

/**
 * Los retrocesos de la sesión y cuántos son por cada 100 palabras presentadas (docs/07 §7.4:
 * «Retrocesos: 4 (0,9 por 100 palabras)»; docs/01 §2.4 los tiene por métrica de primer nivel).
 */
data class Backtracks(
    val count: Int,
    val per100Words: Double,
)

/**
 * Los retrocesos, en los modos que los registran: los del lector RSVP (2 a 5), donde «atrás» es
 * volver una frase. El modo 1, con o sin marcapasos, no tiene «atrás» —se mira hacia atrás con los
 * ojos— y guarda cero; y la marca de relectura no suma (`SessionProgress.count`). Enseñar ese cero
 * sería enseñar un dato que no se midió. Sin palabras presentadas tampoco hay tasa.
 */
fun backtracksOf(session: SessionRecord): Backtracks? {
    val words = session.wordsPresented
    if (session.mode !in BACKTRACK_MODES || words <= 0) return null
    return Backtracks(session.backtrackCount, session.backtrackCount * PER_WORDS.toDouble() / words)
}

/**
 * La fatiga que se declaró (docs/07 §7.4: «Fatiga visual 3 · mental 5»), con las escalas que se
 * preguntaron: la visual y la mental siempre, y las demás cuando se pidieron (`scalesFor`). Una
 * escala que no se preguntó va a `null` y no se enseña.
 */
data class DeclaredFatigue(
    val visual: Int,
    val mental: Int,
    val perceivedDifficulty: Int?,
    val concentration: Int?,
    val subvocalization: Int?,
)

fun declaredFatigueOf(report: FatigueReportRecord): DeclaredFatigue = DeclaredFatigue(
    visual = report.visualFatigue,
    mental = report.mentalFatigue,
    perceivedDifficulty = report.perceivedDifficulty,
    concentration = report.concentration,
    subvocalization = report.subvocalization,
)

/** «Retrocesos: 4 (0,9 por 100 palabras)», o nada donde el modo no los registra. */
fun backtrackLine(backtracks: Backtracks?): UiLine? =
    backtracks?.let { UiLine(R.string.adjustment_backtracks, listOf(it.count, it.per100Words)) }

/**
 * La fatiga declarada, por partes que la pantalla une con su separador: «Fatiga visual 3 · mental
 * 5» y, detrás, las demás escalas que se preguntaron, en el orden de la pantalla de fatiga. Sin
 * informe, una sola parte que lo dice: «sin declarar», y no un hueco.
 */
fun declaredFatigueParts(fatigue: DeclaredFatigue?): List<UiLine> {
    if (fatigue == null) return listOf(UiLine(R.string.adjustment_declared_none))
    return listOfNotNull(
        UiLine(R.string.adjustment_declared_visual, listOf(fatigue.visual)),
        UiLine(R.string.adjustment_declared_mental, listOf(fatigue.mental)),
        fatigue.perceivedDifficulty?.let { UiLine(R.string.adjustment_declared_difficulty, listOf(it)) },
        fatigue.concentration?.let { UiLine(R.string.adjustment_declared_concentration, listOf(it)) },
        fatigue.subvocalization?.let { UiLine(R.string.adjustment_declared_subvocalization, listOf(it)) },
    )
}

private val BACKTRACK_MODES = setOf(
    ReadingMode.RSVP,
    ReadingMode.RSVP_ORP,
    ReadingMode.CHUNKED,
    ReadingMode.GUIDED_FIXATIONS,
)

private const val PER_WORDS = 100
