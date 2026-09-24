package app.lectio.domain

import app.lectio.core.model.AnswerRecord
import app.lectio.core.model.BlockKind
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.QuestionRecord
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepSkipReason
import app.lectio.core.model.StepStatus
import app.lectio.core.model.corpus.CorpusReservation
import app.lectio.engine.metrics.Comprehension
import app.lectio.engine.metrics.ScoreFormula
import app.lectio.qgen.api.GeneratorIds
import app.lectio.qgen.api.Purpose
import app.lectio.qgen.api.QuestionSpec
import java.time.Clock
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.flow.first

/*
 * Las preguntas de un paso `TEST` de una sesión con plan (docs/fase-6-diseno.md §3.4, docs/06 §7):
 * prepararlas al llegar al paso, con el reparto 3 + 3 del par y su retención a los diez minutos, y
 * puntuarlas con el paso en una transacción. Lo usa el cuestionario cuando la navegación le pasa un
 * `stepIndex`: entonces no trabaja sobre la sesión sino sobre el paso, y al terminar no cierra nada.
 */

/**
 * Cómo se reparten las preguntas de un conjunto entre un paso de preguntas y su retención
 * (docs/fase-6-diseno.md §3.4, docs/06 §7), y cuántas hacen falta para qué.
 */
object StepQuestionSplit {
    /**
     * Cuántos ítems que puntúan se piden al generador **como mínimo** en cualquier paso: seis, los del
     * par (3 + 3) y los de una variante del corpus. El generador local no da menos de cuatro, así que
     * pedir tres —lo que enseña un paso del par— sería «sin medir» siempre; y pedir siempre al menos
     * seis deja en la caché conjuntos que sirven a cualquier paso del mismo trozo.
     */
    const val MIN_REQUEST = QuestionSpec.DEFAULT_COUNT

    /**
     * Cada mitad del reparto 3 + 3 cuando el plan no lo dice: lo que enseña un paso del par y lo que
     * guarda la retención.
     */
    const val DEFAULT_KEPT = 3

    /** Una retención con menos de dos ítems no mide nada: con cuatro, 3 + 1 y **sin retención**. */
    const val MIN_KEPT = 2

    /**
     * El suelo de G51 (docs/09 §10), el mismo número que `LocalHeuristicGenerator.MIN_SCORING_ITEMS`:
     * por debajo de cuatro ítems que puntúan, un porcentaje finge una resolución que no hay. El
     * generador no devuelve conjuntos por debajo; un paso del par enseña tres de un conjunto de seis,
     * y su resultado se guarda —es el dato— pero **no es una medida por sí solo**: se enseña como
     * recuento («2 de 3», no «67 %») y solo entra en el adaptativo junto con su par, que es una
     * observación de seis ítems (docs/fase-6-diseno.md §3.4 y §5). Lo mismo una retención de dos o tres.
     */
    const val MIN_SCORING_ITEMS = 4

    /** Si [scoringItems] ítems que puntúan son una medida por sí solos (G51). */
    fun measuresAlone(scoringItems: Int): Boolean = scoringItems >= MIN_SCORING_ITEMS

    /**
     * El orden en que se reparten [n] ítems: las posiciones pares y después las impares. El
     * generador ordena por tipo (los literales primero, la idea principal al final), y tomar los tres
     * primeros daría a la inmediata los literales y a la retención la idea principal.
     */
    fun interleaved(n: Int): List<Int> = (0 until n step 2) + (1 until n step 2)

    /**
     * Reparte [scoring] (los ítems que puntúan de un conjunto, la trampa fuera): [shown] para el paso
     * y, de los que quedan, [kept] para su retención, por [interleaved]. Con seis, 3 + 3 son las
     * posiciones 0, 2, 4 y 1, 3, 5; con cinco, 3 + 2; con cuatro, 3 + 1. Cada parte va en el orden
     * del conjunto.
     */
    fun split(
        scoring: List<QuestionRecord>,
        shown: Int,
        kept: Int,
    ): QuestionShare {
        val ordered = scoring.sortedBy { it.orderIndex }
        val order = interleaved(ordered.size).map { ordered[it] }
        val now = order.take(shown.coerceAtLeast(0))
        val later = order.drop(now.size).take(kept.coerceAtLeast(0))
        return QuestionShare(now.sortedBy { it.orderIndex }, later.sortedBy { it.orderIndex })
    }
}

/** Un reparto: lo que enseña el paso y lo que guarda para su retención. */
data class QuestionShare(
    val shown: List<QuestionRecord>,
    val kept: List<QuestionRecord>,
)

/**
 * Por qué un paso de preguntas no enseña ninguna: «sin medir» con su motivo, que la pantalla dice
 * porque cada uno se arregla distinto. En el paso queda un [StepSkipReason] más grueso; este se
 * deduce otra vez de la lectura y del texto cada vez que se pregunta.
 */
enum class StepUnmeasuredReason {
    /**
     * La lectura por la que pregunta no llegó al final: lo que el cuestionario libre llama «bloque
     * incompleto». Una que llegó al final pero quedó fuera del análisis sí se pregunta
     * ([PrepareStepQuestions]).
     */
    SOURCE_INCOMPLETE,

    /** El texto está reservado para la línea base o una transferencia y entrenar no gasta sus preguntas. */
    RESERVED_TEXT,

    /**
     * Una medida comparable (la línea base) sin variante curada de calidad A sin usar: se agotaron, o el
     * texto no está en el corpus (docs/06 §1). En los dos casos falta material, que es lo que se dice.
     */
    NO_UNUSED_CURATED,

    /**
     * Una medida comparable cuyo trozo **tiene** corpus curado pero ninguna variante de calidad A: falta
     * la revisión de A5 (docs/06 §2.4), así que las variantes siguen intactas y lo que no se puede es
     * usarlas. Separado de [NO_UNUSED_CURATED] porque se arregla al revés: allí no queda material, aquí
     * sobra y falta la firma.
     */
    CURATED_UNSIGNED,

    /** El trozo no dio preguntas que pasaran la puerta de calidad (docs/06 §3.3), o no hay trozo. */
    NO_QUESTIONS,

    /** Una retención a la que el reparto dejó menos de [StepQuestionSplit.MIN_KEPT] ítems. */
    NOT_ENOUGH_ITEMS,

    /** Quien entrena lo saltó. */
    SKIPPED_BY_READER,
}

/** Lo que enseña un paso de preguntas. */
sealed interface StepQuestions {
    /** El paso, tal como quedó guardado. */
    val step: SessionStepRecord

    /** Las preguntas que hay que responder, en orden y con la trampa si le toca. */
    data class Ready(
        override val step: SessionStepRecord,
        val questions: List<QuestionRecord>,
    ) : StepQuestions

    /** «Sin medir»: el paso quedó `SKIPPED` y esto es por qué. */
    data class Unmeasured(
        override val step: SessionStepRecord,
        val reason: StepUnmeasuredReason,
    ) : StepQuestions

    /** Ya se respondieron (el paso está `DONE`): se volvió a él, por ejemplo tras morir la app. */
    data class Answered(
        override val step: SessionStepRecord,
        val questions: List<QuestionRecord>,
    ) : StepQuestions
}

/**
 * Prepara las preguntas de un paso `TEST` **al llegar a él** (docs/fase-6-diseno.md §3.4): sobre el
 * trozo del paso de lectura por el que pregunta, con [PrepareQuestions], y las deja escritas en el
 * paso (`questionSetId`, `questionIds`, y en `questionCount` las que puntúan de verdad) para que
 * retomar enseñe las mismas. Es idempotente: un paso que ya tiene sus preguntas las enseña sin volver
 * a pedirlas, y uno ya respondido o saltado dice lo que es.
 *
 * - **Para qué**: `Purpose.TRAINING` en las sesiones completa y corta; en la línea base,
 *   `Purpose.BASELINE`, que solo admite corpus curado sin usar (regla 8). Un paso de una medida
 *   comparable no reparte nada y enseña **las dos variantes del texto a la vez** ([measure]).
 * - **Cuántas**: el paso enseña su `questionCount`. Si el plan no lo dice, tres en los pasos del par
 *   y en el inmediato que comparte lectura con una retención (el reparto 3 + 3, §3.1 y §3.4), y los
 *   `questionsPerBlock` congelados en la lectura en los demás. Se piden como mínimo
 *   [StepQuestionSplit.MIN_REQUEST], con la *k* congelada en la lectura y la semilla del hash del
 *   trozo, la misma que usa el cuestionario libre: el mismo trozo da las mismas preguntas.
 * - **El reparto 3 + 3**: si el paso tiene una retención que pregunta por la misma lectura (el paso
 *   `MIN_10`), se piden las dos partes, el paso se queda las de [StepQuestionSplit.split] y la
 *   retención el resto, **en la misma escritura** ([SessionRepository.updateSteps]); si al reparto no
 *   le quedan [StepQuestionSplit.MIN_KEPT] para la retención, esta queda `SKIPPED` con
 *   `NOT_ENOUGH_ITEMS`. La trampa va con las inmediatas.
 * - **Una variante curada no se parte** si no hay retención que se lleve el resto, salvo en el par: un
 *   paso así la enseña entera (docs/fase-6-diseno.md §3.2: medio conjunto se perdería). Los dos pasos
 *   del par enseñan tres cada uno, curados o no, para comparar lo mismo con lo mismo.
 * - **Sin medir**: si la lectura no terminó o no llegó al final, el paso queda `SKIPPED` con
 *   `SOURCE_NOT_DONE`; si no hay preguntas, con `NO_QUESTIONS`. Su retención, si todavía no tenía las
 *   suyas, se salta con él y por lo mismo.
 * - **Una lectura completa pero fuera del análisis** (timing no válido, texto mal extraído, ahorro de
 *   batería: docs/fase-6-diseno.md §5) **se pregunta igual**: se leyó entera, así que no es «no
 *   completada», y su comprensión es el dato. Lo que la deja fuera del adaptativo y de las medias
 *   (G57) es su `excludedFromAnalysis`, que ya está en ella; saltarla perdería el dato para nada y, en
 *   la línea base, gastaría el texto reservado sin preguntar sus variantes.
 */
class PrepareStepQuestions(
    private val sessions: SessionRepository,
    private val texts: TextRepository,
    private val questions: QuestionRepository,
    private val prepare: PrepareQuestions,
    private val clock: Clock,
) {
    suspend operator fun invoke(
        sessionId: String,
        stepIndex: Int,
    ): StepQuestions {
        val session = requireNotNull(sessions.get(sessionId)) { "no existe la sesión $sessionId" }
        val steps = sessions.stepsOf(sessionId)
        val step = requireNotNull(steps.firstOrNull { it.stepIndex == stepIndex }) {
            "la sesión $sessionId no tiene el paso $stepIndex"
        }
        val reading = readingOf(steps, step)
        return when {
            step.status == StepStatus.DONE -> StepQuestions.Answered(step, questions.shownBy(step))
            step.status == StepStatus.SKIPPED -> StepQuestions.Unmeasured(step, reasonFor(step, reading, session))
            step.questionIds.isNotEmpty() -> StepQuestions.Ready(reached(step), questions.shownBy(step))
            else -> firstTime(session, steps, step, reading)
        }
    }

    /**
     * Un paso cuyas preguntas ya estaban escritas empieza al llegar a él la primera vez: es el caso de
     * la retención, que recibe las suyas al prepararse el paso inmediato. Las siguientes no escriben.
     */
    private suspend fun reached(step: SessionStepRecord): SessionStepRecord = if (step.startedAt != null) {
        step
    } else {
        step.copy(startedAt = clock.instant()).also { sessions.updateStep(it) }
    }

    private suspend fun firstTime(
        session: SessionRecord,
        steps: List<SessionStepRecord>,
        step: SessionStepRecord,
        reading: SessionStepRecord,
    ): StepQuestions {
        val share = ShareRequest.of(steps, step, reading)
        val purpose = purposeOf(session)
        // solo la que no llegó al final: una completa pero fuera del análisis se pregunta (KDoc)
        val incomplete = reading.status != StepStatus.DONE || !reading.completed
        // una medida comparable no reparte: las dos variantes del texto, juntas (docs/06 §7)
        if (purpose.requiresCurated && !incomplete) return measure(step, reading, purpose)
        val set = if (incomplete) null else resolve(reading, share, purpose)
        val part = set?.let { share.partOf(it, steps, reading) }
        return when {
            incomplete ->
                skip(step, share.fills, StepSkipReason.SOURCE_NOT_DONE, StepUnmeasuredReason.SOURCE_INCOMPLETE)

            set == null || part == null ->
                skip(step, share.fills, StepSkipReason.NO_QUESTIONS, noQuestions(reading, purpose))

            part.shown.size < share.minimum -> if (share.delayed) {
                skip(step, null, StepSkipReason.NOT_ENOUGH_ITEMS, StepUnmeasuredReason.NOT_ENOUGH_ITEMS)
            } else {
                skip(step, share.fills, StepSkipReason.NO_QUESTIONS, noQuestions(reading, purpose))
            }

            else -> ask(step, share, part, set.trap?.takeUnless { share.delayed })
        }
    }

    /**
     * Un paso de una **medida comparable** —la línea base (docs/10 §84b), y mañana la transferencia y los
     * experimentos—: **las dos variantes curadas del texto a la vez y sin reparto** (docs/06 §2.4 y §7),
     * porque una medida comparable son 10–12 ítems y partir un conjunto perdería la mitad para siempre.
     * La regla de oro la aplica el resolutor: solo corpus curado de calidad A nunca usado, así que
     * mientras el corpus no esté firmado (A5) no hay ninguna y el paso queda «sin medir» con
     * `CURATED_UNSIGNED` —las variantes existen y les falta la revisión—, y no con `NO_UNUSED_CURATED`,
     * que es el caso en que de verdad se agotaron ([noQuestions]).
     *
     * Las preguntas van **variante a variante**, cada una en su orden, y no mezcladas por `orderIndex`,
     * que en dos conjuntos distintos se repite. De las trampas se enseña **una**, la de la primera
     * variante: dos medirían lo mismo dos veces y darían dos avisos por un solo indicio, que es lo que
     * `GeneratedQuestionSet` prohíbe dentro de un conjunto (docs/06 §3.1, G61).
     */
    private suspend fun measure(
        step: SessionStepRecord,
        reading: SessionStepRecord,
        purpose: Purpose,
    ): StepQuestions {
        val segment = reading.segmentId?.let { texts.segment(it) }
        val sets = segment?.let { prepare.forMeasure(it, purpose) }.orEmpty()
        val shown = sets.mapIndexed { index, set ->
            (if (index == 0) set.questions else set.scoring).sortedBy { it.orderIndex }
        }.flatten()
        if (shown.none { !it.isTrap }) {
            return skip(step, retention = null, StepSkipReason.NO_QUESTIONS, noQuestions(reading, purpose))
        }
        val now = clock.instant()
        val prepared = step.copy(
            questionSetId = shown.first().questionSetId,
            questionIds = shown.map { it.id },
            questionCount = shown.count { !it.isTrap },
            startedAt = step.startedAt ?: now,
        )
        sessions.updateStep(prepared)
        return StepQuestions.Ready(prepared, shown)
    }

    /** El conjunto del trozo de la lectura, o null si no hay trozo o no hay preguntas. */
    private suspend fun resolve(
        reading: SessionStepRecord,
        share: ShareRequest,
        purpose: Purpose,
    ): StoredQuestionSet? {
        val segment = reading.segmentId?.let { texts.segment(it) } ?: return null
        return prepare(texts.content(segment.textId), segment, share.spec(reading, segment.contentHash), purpose)
    }

    /** Escribe las preguntas del paso y, si le toca, las de su retención, en una escritura. */
    private suspend fun ask(
        step: SessionStepRecord,
        share: ShareRequest,
        part: QuestionShare,
        trap: QuestionRecord?,
    ): StepQuestions {
        val now = clock.instant()
        val shown = (part.shown + listOfNotNull(trap)).sortedBy { it.orderIndex }
        val prepared = step.copy(
            questionSetId = shown.first().questionSetId,
            questionIds = shown.map { it.id },
            questionCount = part.shown.size,
            startedAt = step.startedAt ?: now,
        )
        sessions.updateSteps(listOfNotNull(prepared, share.fills?.keeping(part.kept, now)))
        return StepQuestions.Ready(prepared, shown)
    }

    /** El paso y su retención pendiente, `SKIPPED` con [reason], en una escritura. */
    private suspend fun skip(
        step: SessionStepRecord,
        retention: SessionStepRecord?,
        reason: StepSkipReason,
        why: StepUnmeasuredReason,
    ): StepQuestions {
        val now = clock.instant()
        val skipped = step.skipped(reason, now)
        sessions.updateSteps(listOfNotNull(skipped, retention?.skipped(reason, now)))
        return StepQuestions.Unmeasured(skipped, why)
    }

    /** Qué dice la pantalla de un paso ya saltado: el motivo guardado, afinado con la lectura y el texto. */
    private suspend fun reasonFor(
        step: SessionStepRecord,
        reading: SessionStepRecord,
        session: SessionRecord,
    ): StepUnmeasuredReason = when (step.skipReason) {
        StepSkipReason.SOURCE_NOT_DONE -> StepUnmeasuredReason.SOURCE_INCOMPLETE
        StepSkipReason.NOT_ENOUGH_ITEMS -> StepUnmeasuredReason.NOT_ENOUGH_ITEMS
        StepSkipReason.SKIPPED_BY_READER -> StepUnmeasuredReason.SKIPPED_BY_READER
        StepSkipReason.NO_QUESTIONS, null -> noQuestions(reading, purposeOf(session))
    }

    /**
     * Sin preguntas, por qué: el texto reservado, la regla de oro o que el trozo no dio.
     *
     * En una medida comparable se distinguen los dos casos de la regla de oro, porque no se arreglan
     * igual: el corpus del trozo **sin firmar** (calidad B mientras A5 no lo revise) deja las variantes
     * intactas y lo que falta es la revisión ([PrepareQuestions.curatedUnsigned]); agotadas es que ya se
     * respondieron. Decir lo segundo en el primer caso hace creer que la app gastó el material.
     */
    private suspend fun noQuestions(
        reading: SessionStepRecord,
        purpose: Purpose,
    ): StepUnmeasuredReason {
        val segment = reading.segmentId?.let { texts.segment(it) }
        val reserved = segment?.textId?.let { texts.get(it) }?.reservedFor in RESERVED
        return when {
            segment == null -> StepUnmeasuredReason.NO_QUESTIONS
            reserved && purpose == Purpose.TRAINING -> StepUnmeasuredReason.RESERVED_TEXT
            !purpose.requiresCurated -> StepUnmeasuredReason.NO_QUESTIONS
            prepare.curatedUnsigned(segment) -> StepUnmeasuredReason.CURATED_UNSIGNED
            else -> StepUnmeasuredReason.NO_UNUSED_CURATED
        }
    }

    private companion object {
        /** Las reservas de docs/06 §2.2, por su nombre guardado en `text.reservedFor`. */
        val RESERVED = setOf(CorpusReservation.BASELINE.name, CorpusReservation.TRANSFER.name)
    }
}

/**
 * Cuántas preguntas le tocan a un paso y a quién más afectan: el reparto con el otro paso que pregunta
 * por la misma lectura con otro retraso ([partner]; docs/fase-6-diseno.md §3.4). Lo normal es que el
 * paso inmediato se prepare primero y escriba a la vez las de su retención ([fills]). Un paso de
 * retención que llega sin las suyas ([delayed]) se reparte igual y se queda con la parte guardada, sin
 * las que ya enseñó el otro ([taken]); sin paso inmediato, se queda las primeras del reparto.
 */
private class ShareRequest(
    val delayed: Boolean,
    val partner: SessionStepRecord?,
    /** Cuántas que puntúan le tocan a este paso. */
    val own: Int,
    /** Cuántas le tocan al otro. */
    val other: Int,
) {
    /** La retención que se escribe con este paso: pendiente y todavía sin preguntas. */
    val fills: SessionStepRecord? =
        partner?.takeIf { !delayed && it.status == StepStatus.PENDING && it.questionIds.isEmpty() }

    /** Las que ya enseña el otro paso de la misma lectura: no se repiten. */
    val taken: Set<String> = partner?.questionIds.orEmpty().toSet()

    /** Cuántas van primero en el reparto —las del paso inmediato— y cuántas después. */
    private val first: Int = if (delayed) (if (partner != null) other else 0) else own
    private val second: Int = if (delayed) {
        own
    } else if (fills != null) {
        other
    } else {
        0
    }

    /** Menos de esto y el paso no enseña nada: una retención necesita dos; unas inmediatas, una. */
    val minimum: Int = if (delayed) StepQuestionSplit.MIN_KEPT else 1

    /** Lo que se pide al generador: todas las partes, y nunca menos de [StepQuestionSplit.MIN_REQUEST]. */
    fun spec(
        reading: SessionStepRecord,
        segmentHash: String,
    ) = QuestionSpec(
        count = maxOf(first + second, StepQuestionSplit.MIN_REQUEST),
        optionCount = reading.config.optionCount.takeIf { it >= 2 } ?: QuestionSpec.DEFAULT_OPTIONS,
        // la del cuestionario libre: el mismo trozo, las mismas preguntas (ComprehensionViewModel)
        seed = segmentHash.hashCode().toLong(),
    )

    /**
     * Lo que enseña este paso ([QuestionShare.shown]) y lo que se guarda para su retención
     * ([QuestionShare.kept]). Una variante curada se enseña entera si no hay retención que se lleve el
     * resto y la lectura no es del par.
     */
    fun partOf(
        set: StoredQuestionSet,
        steps: List<SessionStepRecord>,
        reading: SessionStepRecord,
    ): QuestionShare {
        val whole = set.set.generatorId == GeneratorIds.CURATED &&
            !delayed &&
            partner == null &&
            reading.stepIndex !in comparedPair(steps)
        val split = if (whole) {
            QuestionShare(set.scoring.sortedBy { it.orderIndex }, emptyList())
        } else {
            StepQuestionSplit.split(set.scoring, first, second)
        }
        val mine = (if (delayed) split.kept else split.shown).filterNot { it.id in taken }
        return QuestionShare(mine, if (delayed) emptyList() else split.kept)
    }

    companion object {
        fun of(
            steps: List<SessionStepRecord>,
            step: SessionStepRecord,
            reading: SessionStepRecord,
        ): ShareRequest {
            val delayed = step.delayBucket.isDelayed
            val partner = steps.firstOrNull {
                it.kind == BlockKind.TEST &&
                    it.stepIndex != step.stepIndex &&
                    it.aboutStepIndex == step.aboutStepIndex &&
                    it.delayBucket.isDelayed != delayed
            }
            // el reparto 3 + 3: los pasos del par y la lectura con retención (docs/fase-6-diseno.md §3.1)
            val halved = partner != null || reading.stepIndex in comparedPair(steps)
            return ShareRequest(
                delayed = delayed,
                partner = partner,
                own = step.questionCount ?: defaultCount(delayed, halved, reading),
                other = partner?.questionCount ?: defaultCount(!delayed, halved, reading),
            )
        }

        private val DelayBucket?.isDelayed: Boolean get() = this != null && this != DelayBucket.IMMEDIATE

        /**
         * Cuántas le tocan a un paso cuyo plan no lo dice: a una retención, la otra mitad del par; a unas
         * inmediatas que se reparten 3 + 3 ([halved]: un paso del par o uno con retención), la mitad que
         * enseñan, tres (§3.1 y §3.4); a las demás, los ítems por bloque congelados en la lectura, o los de
         * siempre si la fila no los tiene (-1, v4).
         */
        private fun defaultCount(
            delayed: Boolean,
            halved: Boolean,
            reading: SessionStepRecord,
        ): Int = if (delayed || halved) {
            StepQuestionSplit.DEFAULT_KEPT
        } else {
            reading.config.questionsPerBlock.takeIf { it > 0 } ?: QuestionSpec.DEFAULT_COUNT
        }
    }
}

/** La retención con la parte guardada del reparto, o `SKIPPED` si no llega a [StepQuestionSplit.MIN_KEPT]. */
private fun SessionStepRecord.keeping(
    kept: List<QuestionRecord>,
    now: Instant,
): SessionStepRecord = if (kept.size < StepQuestionSplit.MIN_KEPT) {
    skipped(StepSkipReason.NOT_ENOUGH_ITEMS, now)
} else {
    copy(questionSetId = kept.first().questionSetId, questionIds = kept.map { it.id }, questionCount = kept.size)
}

private fun SessionStepRecord.skipped(
    reason: StepSkipReason,
    now: Instant,
): SessionStepRecord = copy(status = StepStatus.SKIPPED, skipReason = reason, completedAt = now)

/** El paso de lectura por el que pregunta un paso de preguntas. */
private fun readingOf(
    steps: List<SessionStepRecord>,
    step: SessionStepRecord,
): SessionStepRecord {
    val about = requireNotNull(step.aboutStepIndex) {
        "el paso ${step.stepIndex} de ${step.sessionId} no pregunta por ninguna lectura"
    }
    return requireNotNull(steps.firstOrNull { it.stepIndex == about }) {
        "la sesión ${step.sessionId} no tiene el paso $about por el que pregunta el ${step.stepIndex}"
    }
}

/**
 * Para qué se pregunta en una sesión: por **por qué existe** ([purposeOf] del origen), que es la misma
 * regla que sigue la navegación desde una lectura hasta su cuestionario. La línea base mide; lo demás,
 * hoy, entrena.
 */
private fun purposeOf(session: SessionRecord): Purpose = purposeOf(session.plannedBy)

/**
 * Las preguntas que enseña un paso, en el orden de `questionIds`, cargadas de su conjunto: uno
 * normalmente, dos en la línea base ([questionSetIdOf]).
 */
internal suspend fun QuestionRepository.shownBy(step: SessionStepRecord): List<QuestionRecord> {
    val sets = step.questionIds.map(::questionSetIdOf).distinct().associateWith { load(it) }
    return step.questionIds.map { id ->
        val set = checkNotNull(sets[questionSetIdOf(id)]) { "no existe el conjunto de la pregunta $id" }
        checkNotNull(set.questions.firstOrNull { it.id == id }) { "no existe la pregunta $id" }
    }
}

/**
 * Lo que queda de puntuar un paso de preguntas: el paso y la lectura como quedaron, la comprensión,
 * las respuestas y el retraso real.
 */
data class StepScore(
    /** El paso de preguntas, `DONE` con su propio resultado. */
    val step: SessionStepRecord,
    /** La lectura por la que pregunta: con su comprensión si las preguntas eran las inmediatas. */
    val reading: SessionStepRecord,
    /** null = sin medir: no había ningún ítem que puntuara. */
    val comprehension: Comprehension?,
    val answers: List<AnswerRecord>,
    /** La velocidad efectiva de la lectura (solo las inmediatas la dan); null sin comprensión. */
    val effectiveWpm: Double?,
    val scoreFormulaId: String,
    /**
     * El retraso real (docs/06 §7: «se guarda siempre, no el nominal»): de que terminó la lectura
     * (`completedAt`) a que se respondió (`answeredAt`). null si falta alguno de los dos.
     */
    val delay: Duration?,
    /** false si el paso ya estaba puntuado: esto es lo que había guardado y no se escribió nada. */
    val recorded: Boolean,
) {
    /** Los ítems que puntuaron, la trampa fuera. */
    val scoringItems: Int get() = comprehension?.scoredItems ?: 0

    /** Si el resultado es una medida por sí solo o se enseña como recuento (G51, [StepQuestionSplit]). */
    val measuresAlone: Boolean get() = StepQuestionSplit.measuresAlone(scoringItems)
}

/**
 * Puntúa un paso de preguntas como [ScoreAnswers] —la bruta y la corregida con la *k* de sus ítems,
 * la trampa fuera— y lo guarda todo con [SessionRepository.completeQuestionStep], en una transacción:
 *
 * - **las respuestas**, una por pregunta que enseñó el paso (la que no llega en las selecciones
 *   cuenta como dejada en blanco), con el `stepIndex` de la **lectura** por la que preguntan, su
 *   `delayBucket` y su `answeredAt`;
 * - **el paso de preguntas**, `DONE`, con su propia comprensión y con el tiempo que se tardó en
 *   responder (la suma de los tiempos de respuesta medidos, una en blanco son 0). No tiene velocidad
 *   efectiva —no leyó nada—, así que su `scoreFormulaId` sigue en `NONE`, y queda **siempre fuera del
 *   análisis**
 *   (`excludedFromAnalysis = true`): no es una observación —la observación es la lectura
 *   (docs/fase-6-diseno.md §5)—, y así ninguna consulta de «pasos con comprensión y dentro del
 *   análisis» (los máximos del perfil, las estadísticas) cuenta como lectura una retención a los diez
 *   minutos, ni dos veces la comprensión inmediata. Lo que cuenta es la exclusión de la lectura;
 * - si las preguntas son las **inmediatas**, **el paso de lectura** con su comprensión, su corregida y
 *   su velocidad efectiva, con el `achievedWpm` de esa lectura y la fórmula de los ajustes, que se
 *   congela ahí (docs/04 §7.2). Una **retención** (`MIN_10`) no toca la lectura: su resultado se queda
 *   en su propio paso, y su retraso real se lee de `answeredAt` frente al `completedAt` de la lectura.
 *
 * Es idempotente: un paso ya puntuado no se vuelve a escribir —`completeQuestionStep` no escribe nada
 * si el paso ya no estaba pendiente— y se devuelve lo guardado, con `recorded = false`.
 */
class ScoreStepQuestions(
    private val sessions: SessionRepository,
    private val questions: QuestionRepository,
    private val settings: SettingsRepository,
    private val clock: Clock,
) {
    suspend operator fun invoke(
        sessionId: String,
        stepIndex: Int,
        selections: List<Selection>,
    ): StepScore {
        val step = requireNotNull(sessions.step(sessionId, stepIndex)) {
            "la sesión $sessionId no tiene el paso $stepIndex"
        }
        val reading = readingOf(sessions.stepsOf(sessionId), step)
        return if (step.status == StepStatus.DONE) stored(step, reading) else score(step, reading, selections)
    }

    private suspend fun score(
        step: SessionStepRecord,
        reading: SessionStepRecord,
        selections: List<Selection>,
    ): StepScore {
        val delay = requireNotNull(step.delayBucket) { "el paso de preguntas ${step.stepIndex} no dice su retraso" }
        require(step.status == StepStatus.PENDING && step.questionIds.isNotEmpty()) {
            "el paso ${step.stepIndex} de ${step.sessionId} no tiene preguntas que puntuar: " +
                "se preparan con PrepareStepQuestions"
        }
        val shown = questions.shownBy(step)
        val now = clock.instant()
        val given = selections.associateBy { it.questionId }
        val answered = shown.map { q -> q to (given[q.id] ?: blank(q)) }
        val answers = answered.map { (question, selection) ->
            AnswerRecord(
                sessionId = step.sessionId,
                blockId = null,
                questionId = question.id,
                selectedIndex = selection.selectedIndex,
                isCorrect = AnswerScoring.isCorrect(question, selection),
                responseMillis = selection.responseMillis,
                confidence = selection.confidence,
                delayBucket = delay,
                stepIndex = reading.stepIndex,
                answeredAt = now,
            )
        }
        val optionCount = AnswerScoring.optionCountOf(shown)
        // los pesos por tipo que congeló la lectura que se mide (docs/10 §81d), como el par en el adaptativo
        val comprehension = AnswerScoring.comprehensionOf(answered, optionCount, reading.config.questionTypeWeights)
        // la fórmula en vigor al medir, que se congela en la lectura (docs/04 §7.2, docs/10 §122d)
        val formula = ScoreFormula.byId(settings.preferences.first().scoreFormulaId) ?: ScoreFormula.ChanceCorrected
        val done = step.copy(
            status = StepStatus.DONE,
            completed = true,
            startedAt = step.startedAt ?: now,
            completedAt = now,
            // el tiempo activo de un paso de preguntas es lo que se tardó en responderlas, medido ítem a
            // ítem con `nanoTime` (una en blanco son 0 ms). Así los cuatro tipos de paso guardan lo que
            // midieron —la lectura su reloj de bloque, el ejercicio su pasada, el calentamiento su
            // guion— y el tiempo activo de la sesión, que el perfil suma como minutos, es la suma de
            // todo lo que se hizo y no una mezcla de unos pasos sí y otros no.
            activeMillis = answers.sumOf { it.responseMillis },
            comprehension = comprehension?.raw,
            comprehensionCorrected = comprehension?.corrected,
            // no es una observación: lo es la lectura, que lleva su propia exclusión (KDoc)
            excludedFromAnalysis = true,
        )
        val scoredReading = reading.takeIf { delay == DelayBucket.IMMEDIATE }
            ?.scored(comprehension, optionCount, formula)
        val recorded = sessions.completeQuestionStep(done, answers, scoredReading)
        return if (recorded) {
            StepScore(
                step = done,
                reading = scoredReading ?: reading,
                comprehension = comprehension,
                answers = answers,
                effectiveWpm = scoredReading?.effectiveWpm,
                scoreFormulaId = scoredReading?.scoreFormulaId ?: ScoreFormula.NONE,
                delay = delayOf(answers, reading),
                recorded = true,
            )
        } else {
            stored(step, reading)
        }
    }

    /** Lo que ya estaba guardado de un paso puntuado, vuelto a medir desde sus respuestas. */
    private suspend fun stored(
        step: SessionStepRecord,
        reading: SessionStepRecord,
    ): StepScore {
        val saved = checkNotNull(sessions.step(step.sessionId, step.stepIndex)) { "el paso desapareció: $step" }
        val read = checkNotNull(sessions.step(reading.sessionId, reading.stepIndex)) { "la lectura desapareció" }
        val shown = questions.shownBy(saved)
        val answers = questions.answersOf(saved.sessionId).filter {
            it.stepIndex == read.stepIndex && it.delayBucket == saved.delayBucket && it.questionId in saved.questionIds
        }
        val byId = answers.associateBy { it.questionId }
        val answered = shown.mapNotNull { q ->
            byId[q.id]?.let { q to Selection(q.id, it.selectedIndex, it.responseMillis, it.confidence) }
        }
        val immediate = saved.delayBucket == DelayBucket.IMMEDIATE
        return StepScore(
            step = saved,
            reading = read,
            comprehension = AnswerScoring.comprehensionOf(
                answered,
                AnswerScoring.optionCountOf(shown),
                read.config.questionTypeWeights,
            ),
            answers = answers,
            effectiveWpm = read.effectiveWpm.takeIf { immediate },
            scoreFormulaId = if (immediate) read.scoreFormulaId else ScoreFormula.NONE,
            delay = delayOf(answers, read),
            recorded = false,
        )
    }

    /** Una pregunta que no llegó entre las selecciones: sin responder, que cuenta como fallo y se guarda distinto. */
    private fun blank(question: QuestionRecord) = Selection(question.id, selectedIndex = null, responseMillis = 0L)

    private fun delayOf(
        answers: List<AnswerRecord>,
        reading: SessionStepRecord,
    ): Duration? {
        val readAt = reading.completedAt
        val answeredAt = answers.mapNotNull { it.answeredAt }.maxOrNull()
        return if (readAt != null && answeredAt != null) Duration.between(readAt, answeredAt) else null
    }
}

/** La lectura con la comprensión de sus preguntas inmediatas y su velocidad efectiva (docs/04 §7.2). */
private fun SessionStepRecord.scored(
    comprehension: Comprehension?,
    optionCount: Int,
    formula: ScoreFormula,
): SessionStepRecord = copy(
    comprehension = comprehension?.raw,
    comprehensionCorrected = comprehension?.corrected,
    effectiveWpm = comprehension?.let { formula.effectiveWpm(achievedWpm, it.raw, optionCount) },
    scoreFormulaId = if (comprehension == null) ScoreFormula.NONE else formula.id,
)
