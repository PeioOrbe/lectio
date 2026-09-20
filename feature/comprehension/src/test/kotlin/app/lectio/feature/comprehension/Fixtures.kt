package app.lectio.feature.comprehension

import app.lectio.core.model.QuestionRecord
import app.lectio.core.model.QuestionType
import app.lectio.engine.metrics.Comprehension
import app.lectio.engine.metrics.ScoreFormula
import app.lectio.engine.metrics.ScoredItem

private const val STEM = "¿Qué le ocurre a la tubería del pozo con el paso de los años?"
private val OPTIONS = listOf("Sobresale más", "Se hunde", "Se inclina", "Se oxida")

internal fun question(
    index: Int,
    type: QuestionType = QuestionType.LITERAL,
    trap: Boolean = false,
    evidence: IntRange? = 0..40,
) = QuestionRecord(
    id = "set-1#$index",
    questionSetId = "set-1",
    orderIndex = index,
    type = type,
    stem = STEM,
    options = OPTIONS,
    correctIndex = 0,
    optionCount = OPTIONS.size,
    sourceCharStart = evidence?.first,
    sourceCharEnd = evidence?.last,
    isTrap = trap,
)

/** Un bloque leído a 420 WPM con cuatro de seis aciertos: el caso corriente. */
internal fun result(comprehension: Comprehension? = comprehensionOf(correct = 4)): BlockResult {
    val effective = comprehension?.let { ScoreFormula.ChanceCorrected.effectiveWpm(WPM, it.raw, 4) }
    return BlockResult(
        achievedWpm = WPM,
        comprehension = comprehension,
        effectiveWpm = effective,
        scoreFormulaId = if (comprehension == null) ScoreFormula.NONE else ScoreFormula.CHANCE_CORRECTED,
        wordsPresented = 412,
        activeMillis = 58_800,
    )
}

internal fun comprehensionOf(
    correct: Int,
    trapFailed: Boolean = false,
): Comprehension? {
    val scoring = QuestionType.entries.mapIndexed { i, type -> ScoredItem(type, isCorrect = i < correct) }
    val trap = ScoredItem(QuestionType.LITERAL, isCorrect = !trapFailed, isTrap = true)
    return Comprehension.of(scoring + trap, optionCount = 4)
}

private const val WPM = 420.0
