package app.lectio.engine.strength

import app.lectio.core.model.DoubtKind
import app.lectio.core.model.DoubtOutcome
import app.lectio.core.model.ExerciseAnswer
import app.lectio.core.model.FieldOrigin
import app.lectio.core.model.LoadOrigin
import app.lectio.core.model.StrengthConfigSnapshot
import app.lectio.core.model.StrengthDoubtValues
import app.lectio.core.model.StrengthExercise
import app.lectio.core.model.StrengthSetRecord

/**
 * Lo que una respuesta hace con su serie ([AnswerRules]).
 *
 * @property set la serie con la respuesta aplicada. Es la única que cambia: una respuesta solo cambia su serie.
 * @property outcome cómo acaba la duda: [DoubtOutcome.CONFIRMED] si la respuesta es lo detectado, y si no,
 *   [DoubtOutcome.CORRECTED].
 * @property moot las otras dudas de esta serie que dejan de tener sentido ([DoubtOutcome.MOOT]): las reps y la carga
 *   de lo que «no era una serie», y la carga de lo que resultó ser de dominadas.
 * @property newDoubts la de la carga, si el cambio de ejercicio obliga a leerla y sale dudosa: de dominadas a barra.
 */
data class AnswerOutcome(
    val set: StrengthSetRecord,
    val outcome: DoubtOutcome,
    val moot: Set<DoubtKind>,
    val newDoubts: List<DoubtDraft>,
)

/**
 * Lo que hace una respuesta del usuario con su serie (G758): **la misma regla** en el descanso, al terminar y en
 * «Corregir esta serie», para que una serie no valga distinto según dónde se contestó.
 *
 * El origen del campo y el resultado de la duda salen de la misma comparación de cadenas, las dos en su forma
 * canónica (G715): la respuesta igual a lo detectado es una confirmación, y distinta, una corrección. Dos respuestas
 * dicen del campo algo que la comparación no dice: «no lo sé» deja la carga «sin medir», y «no era una serie» deja el
 * ejercicio corregido aunque se confirmara, porque es lo que la distingue de una serie sin clasificar (G734).
 *
 * Lo que **no** hace: no escribe la duda —eso es de `:domain`, con lo que esto devuelve— y no toca las demás series.
 * Que una pase a «no era una serie» agranda la ventana de la lectura de la siguiente, y la carga de esa no se vuelve
 * a juzgar aquí.
 */
object AnswerRules {
    /**
     * [answer] a la duda [kind] de [set], que proponía [detected] —null si no proponía nada—; las dos en la forma
     * canónica de [kind], o [IllegalArgumentException].
     *
     * - **Reps**: las respondidas.
     * - **Carga**: el peso respondido, o «sin medir» con [StrengthDoubtValues.UNMEASURED]. Una serie de dominadas no
     *   tiene carga que contestar —es el peso corporal—, y se rechaza.
     * - **Ejercicio**: el respondido, y la carga sigue su camino. A dominadas, el peso corporal, sin nada leído, y la
     *   duda de la carga deja de tener sentido; de dominadas a una barra, la carga se juzga como en [SetJudge.judge],
     *   con [readings], [previousSets] y [config], y si sale dudosa, una duda nueva. Entre dos barras, o de ningún
     *   ejercicio a una barra, la carga no cambia. «No era una serie» deja la serie sin ejercicio, y sus reps y su
     *   carga, que ya no cuentan, como estaban y sin nada que preguntar.
     *
     * El camino de la carga de [set] es el que dice su origen: el peso corporal con [LoadOrigin.BODY_WEIGHT], y la
     * barra con cualquier otro. [previousSets] son las de la sesión, como en [SetJudge.judge].
     */
    @Suppress("LongParameterList") // la serie, la duda, su respuesta y lo que hace falta para volver a leer la carga
    fun apply(
        set: StrengthSetRecord,
        kind: DoubtKind,
        detected: String?,
        answer: String,
        readings: List<LoadReading>,
        previousSets: List<StrengthSetRecord>,
        config: StrengthConfigSnapshot,
    ): AnswerOutcome {
        require(StrengthDoubtValues.isCanonical(kind, answer)) { "«$answer» no es un valor de $kind en su forma" }
        require(detected == null || StrengthDoubtValues.isCanonical(kind, detected)) {
            "lo detectado va en su forma canónica: «$detected» no es un valor de $kind"
        }
        val previousEnd = SetJudge.previousSetEnd(set.sessionId, set.orderIndex, previousSets)
        val confirmed = answer == detected
        val origin = if (confirmed) FieldOrigin.CONFIRMED else FieldOrigin.CORRECTED
        val change = when (kind) {
            DoubtKind.REPS -> {
                val reps = checkNotNull(StrengthDoubtValues.decodeReps(answer))
                Change(set.copy(repCount = reps, repCountOrigin = origin))
            }
            DoubtKind.LOAD -> Change(answerLoad(set, answer, confirmed))
            DoubtKind.EXERCISE -> {
                val exercise = checkNotNull(StrengthDoubtValues.decodeExercise(answer))
                answerExercise(set, exercise, origin) {
                    SetJudge.judgeBarLoad(set.startMicros, previousEnd, readings, config)
                }
            }
        }
        return AnswerOutcome(
            set = change.set,
            outcome = if (confirmed) DoubtOutcome.CONFIRMED else DoubtOutcome.CORRECTED,
            moot = change.moot,
            newDoubts = change.newDoubts,
        )
    }

    private fun answerLoad(
        set: StrengthSetRecord,
        answer: String,
        confirmed: Boolean,
    ): StrengthSetRecord {
        require(set.exercise != StrengthExercise.PULL_UP && set.loadOrigin != LoadOrigin.BODY_WEIGHT) {
            "la carga de unas dominadas es el peso corporal, y no se contesta: ${set.id}"
        }
        return if (StrengthDoubtValues.isUnmeasured(answer)) {
            set.copy(loadKg = null, loadOrigin = LoadOrigin.UNMEASURED)
        } else {
            set.copy(
                loadKg = checkNotNull(StrengthDoubtValues.decodeLoad(answer)),
                loadOrigin = if (confirmed) LoadOrigin.CONFIRMED else LoadOrigin.CORRECTED,
            )
        }
    }

    /** [barLoad] solo se juzga si hace falta: al pasar de dominadas a una barra. */
    private fun answerExercise(
        set: StrengthSetRecord,
        answer: ExerciseAnswer,
        origin: FieldOrigin,
        barLoad: () -> LoadJudgement,
    ): Change = when (answer) {
        ExerciseAnswer.NotASet -> Change(
            set = set.copy(exercise = null, exerciseOrigin = FieldOrigin.CORRECTED),
            moot = setOf(DoubtKind.REPS, DoubtKind.LOAD),
        )
        is ExerciseAnswer.Is -> {
            val chosen = set.copy(exercise = answer.exercise, exerciseOrigin = origin)
            val wasBodyWeight = set.loadOrigin == LoadOrigin.BODY_WEIGHT
            val isBodyWeight = answer.exercise == StrengthExercise.PULL_UP
            when {
                isBodyWeight && !wasBodyWeight -> Change(
                    set = chosen.withLoad(LoadJudgement.BODY_WEIGHT),
                    moot = setOf(DoubtKind.LOAD),
                )
                wasBodyWeight && !isBodyWeight -> barLoad().let { load ->
                    Change(set = chosen.withLoad(load), newDoubts = listOfNotNull(load.doubt))
                }
                else -> Change(set = chosen)
            }
        }
    }

    /** La serie con los cinco campos de su carga sustituidos por los de [load]. */
    private fun StrengthSetRecord.withLoad(load: LoadJudgement): StrengthSetRecord = copy(
        loadKg = load.loadKg,
        loadOrigin = load.origin,
        detectedLoadKg = load.detectedKg,
        loadConfidence = load.confidence,
        discsRead = load.discsRead,
    )

    /** Lo que una respuesta cambia, sin cómo acaba su duda, que es la misma cuenta para las tres. */
    private class Change(
        val set: StrengthSetRecord,
        val moot: Set<DoubtKind> = emptySet(),
        val newDoubts: List<DoubtDraft> = emptyList(),
    )
}
