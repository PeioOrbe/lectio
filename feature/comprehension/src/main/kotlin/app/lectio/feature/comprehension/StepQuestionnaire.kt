package app.lectio.feature.comprehension

import android.util.Log
import app.lectio.core.model.BlockKind
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.QuestionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepSkipReason
import app.lectio.core.model.StepStatus
import app.lectio.domain.PrepareStepQuestions
import app.lectio.domain.ScheduleRetentionOnClose
import app.lectio.domain.ScoreStepQuestions
import app.lectio.domain.Selection
import app.lectio.domain.SessionRepository
import app.lectio.domain.StepQuestions
import app.lectio.domain.StepScore
import app.lectio.domain.StepUnmeasuredReason
import app.lectio.domain.TextRepository
import app.lectio.engine.metrics.ScoreFormula
import java.time.Clock
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CancellationException

/**
 * El cuestionario de un paso `TEST` de una sesión con plan (docs/06 §7, docs/06 §7): lo
 * que [ComprehensionViewModel] hace en lugar del cuestionario libre cuando la navegación le pasa un
 * `stepIndex`. No trabaja sobre la sesión sino sobre el paso, y al terminar no cierra nada: el anfitrión
 * de la sesión sigue con el paso siguiente.
 *
 * - **Preparar**: [PrepareStepQuestions], al llegar al paso. Enseña las preguntas del paso —las mismas si
 *   ya se prepararon, que es lo que hace que retomar enseñe las mismas—; o «sin medir» con su motivo si
 *   el paso quedó saltado; o, si ya estaba puntuado (el proceso murió en la corrección), su corrección.
 * - **Puntuar**: [ScoreStepQuestions], que guarda las respuestas, el paso y, si son las inmediatas, la
 *   comprensión de la lectura, en una transacción, y no escribe dos veces. Las respuestas **no** pasan por
 *   `ScoreAnswers`, que las guardaría otra vez y colgadas del paso 0 (docs/06 §7).
 * - **Y programar las pruebas diferidas de esa lectura** ([ScheduleRetentionOnClose]), justo después de
 *   puntuar unas inmediatas y solo entonces: es la misma regla que sigue el cuestionario de una sesión de un
 *   texto —las anota quien escribe la comprensión inmediata— y su KDoc razona por qué ahí. **Una retención
 *   (`MIN_10`) no anota nada**: no escribe la comprensión de ninguna lectura, así que no cierra ninguna.
 * - **Qué cifra enseña la corrección**: con las inmediatas, los tres números de la lectura (docs/10 §123)
 *   si puntuaron cuatro ítems o más; con menos, su WPM con los aciertos en recuento, «2 de 3» (G51). Con la
 *   retención, solo el recuento y sin WPM: la velocidad de aquella lectura ya salió con su comprensión
 *   inmediata, y la retención no la cambia.
 * - **La retención dice el retraso real** (docs/06 §7): antes de responder, los minutos que han pasado
 *   desde que terminó la lectura; en la corrección, los que había al responder.
 * - **Las inmediatas dicen si su retención queda sin medir** ([StepContext.retentionUnmeasured]): el
 *   reparto la salta si no le quedan dos ítems, y se salta con ellas si ellas no se miden; el anfitrión
 *   nunca llega a un paso saltado, así que si no se dice aquí no se dice nunca.
 * - **Guardado, no se pierde**: si lo que falla es leer el texto para la evidencia, después de guardar, la
 *   corrección se enseña sin evidencia; un fallo antes de guardar deja el paso pendiente y lo dice
 *   ([StepFailure.SAVE]).
 */
@Suppress("LongParameterList") // el paso, sus dos casos de uso y lo que se lee para enseñarlo, cada uno con su nombre
internal class StepQuestionnaire(
    private val sessionId: String,
    private val stepIndex: Int,
    private val sessions: SessionRepository,
    private val texts: TextRepository,
    private val prepare: PrepareStepQuestions,
    private val score: ScoreStepQuestions,
    private val closeRetention: ScheduleRetentionOnClose,
    private val clock: Clock,
) {
    /** Lo primero que se enseña: las preguntas, «sin medir» o, si el paso ya se puntuó, su corrección. */
    suspend fun load(askConfidence: Boolean): ComprehensionUiState =
        when (val prepared = prepare(sessionId, stepIndex)) {
            is StepQuestions.Ready -> ComprehensionUiState.Answering(
                questions = prepared.questions,
                index = 0,
                askConfidence = askConfidence,
                step = contextOf(prepared.step, readingOf(prepared.step), clock.instant())
                    .copy(retentionUnmeasured = retentionUnmeasured(prepared.step)),
            )

            is StepQuestions.Unmeasured -> {
                val reading = readingOf(prepared.step)
                val context = contextOf(prepared.step, reading, clock.instant())
                    .copy(retentionUnmeasured = retentionUnmeasured(prepared.step))
                ComprehensionUiState.Unmeasured(
                    reason = reasonOf(prepared.reason),
                    result = if (context.retention) null else unmeasuredResultOf(reading),
                    step = context,
                )
            }

            is StepQuestions.Answered -> {
                // ya puntuado: ScoreStepQuestions no vuelve a escribir y devuelve lo guardado
                val stored = score(sessionId, stepIndex, emptyList())
                reviewed(stored, prepared.questions, stored.answers.associate { it.questionId to it.selectedIndex })
            }
        }

    /**
     * Puntúa y guarda lo respondido a [questions]. Si otro ya lo había puntuado —un doble toque que llegó
     * antes—, se enseña lo que quedó guardado, no lo de esta pantalla.
     */
    suspend fun correct(
        questions: List<QuestionRecord>,
        selections: List<Selection>,
    ): ComprehensionUiState.Reviewed {
        val scored = score(sessionId, stepIndex, selections)
        scheduleProbesFor(scored)
        val chosen = if (scored.recorded) {
            selections.associate { it.questionId to it.selectedIndex }
        } else {
            scored.answers.associate { it.questionId to it.selectedIndex }
        }
        return reviewed(scored, questions, chosen)
    }

    /**
     * Las citas diferidas de la lectura que [scored] acaba de medir (docs/06 §7), **solo con las
     * inmediatas**: una retención no escribe la comprensión de ninguna lectura, así que no cierra ninguna, y
     * anotar desde ella pondría la cita sobre la lectura equivocada.
     *
     * Se llama aunque el paso ya estuviera puntuado (`recorded == false`): `ScheduleRetention` es idempotente
     * **por ventana** y completa la que falte, que es justo el caso de un cierre que murió a medias entre
     * escribir la sonda de 24 h y la de 7 días.
     *
     * **Con el `blockId` del primer fragmento de esa lectura, no a null.** Un paso de lectura puede dejar
     * varios fragmentos (`session_block`, G17) y ninguno la describe entera, pero el `originBlockId` no
     * está ahí para describirla: es por donde `OpenRetentionProbe.readingOf` **encuentra el paso**, y su
     * único respaldo —el espejo del paso 0— solo vale en una sesión de un texto. Sin él, con plan, la sonda
     * se escribe y no se puede abrir nunca.
     *
     * **Lo que eso deja fuera, dicho en voz alta:** `retention_probe` tiene un índice único por
     * `(originSessionId, delayBucket)`, así que **una sesión con plan gana un solo par de citas** —las de la
     * primera de sus lecturas que las pueda tener: texto propio y con preguntas—. Las demás lecturas de esa
     * sesión no dan sonda diferida, y no hay ninguna pantalla que prometa lo contrario (Ajustes lo dice en
     * singular: «al terminar de leer **un** texto tuyo … quedan anotadas dos pruebas más **sobre él**»).
     * Cambiarlo sería colgar la sonda del paso y no de la sesión, y eso es un cambio de esquema.
     */
    private suspend fun scheduleProbesFor(scored: StepScore) {
        if (scored.step.delayBucket != DelayBucket.IMMEDIATE) return
        // El fragmento de **esa** lectura, y no `null`: `OpenRetentionProbe.readingOf` localiza el paso de
        // lectura por el `originBlockId` de la sonda, y solo cae en el espejo del paso 0 cuando la sesión es
        // de un texto (`planKind == READING`). Con plan y sin bloque, la sonda se escribe y **no se puede
        // abrir nunca** —sale `Unusable(NO_READING_STEP)`—, y encima ocupa la única plaza que el índice
        // único `(originSessionId, delayBucket)` da a la sesión, así que ninguna otra lectura suya podría
        // tenerla. Sin fragmento no se programa: una cita que no se puede responder ensucia la medida más
        // que no tenerla, porque el trabajador la avisa y el censo la cuenta como omisión del lector.
        closeRetention.scheduleDeferredProbes(
            texts = texts,
            origin = ProbeOrigin(
                sessionId = sessionId,
                // El fragmento de **esa** lectura, y no `null`: es por donde `OpenRetentionProbe.readingOf`
                // encuentra el paso, y su respaldo —el espejo del paso 0— solo vale en una sesión de un
                // texto. Se busca aquí dentro, y no antes de llamar, para que un fallo de la base al
                // pedirlo lo absorba `scheduleDeferredProbes` como todos los demás: cuando esto corre la
                // comprensión ya está escrita, y perder la cita no puede tirar la corrección.
                blockId = blockOfReading(scored),
                questionSetId = scored.step.questionSetId,
                segmentId = scored.reading.segmentId,
                readEndedAt = scored.reading.completedAt,
            ),
        )
    }

    /**
     * El fragmento por el que se localiza la lectura de [scored], o null si no lo hay o si la base no lo
     * puede decir: en los dos casos no hay cita, que es preferible a una que no se pueda abrir.
     *
     * **Absorbe su fallo aquí y no en `scheduleDeferredProbes`**, aunque esa función tenga su propio
     * `runCatching`: los argumentos de una llamada se evalúan **antes** de entrar en ella, así que una
     * excepción al buscar el bloque nunca llegaría a esa red y se llevaría por delante la corrección que
     * ya está escrita. `CancellationException` sí sube: cancelar no es fallar.
     */
    private suspend fun blockOfReading(scored: StepScore): String? = runCatching {
        sessions.blocksOf(sessionId).firstOrNull { it.stepIndex == scored.reading.stepIndex }?.id
    }
        .onFailure { if (it is CancellationException) throw it }
        .getOrNull()

    private suspend fun reviewed(
        scored: StepScore,
        questions: List<QuestionRecord>,
        chosen: Map<String, Int?>,
    ): ComprehensionUiState.Reviewed {
        val reading = scored.reading
        val passage = reading.segmentId?.let { passageOf(it) }
        val items = questions.map { question ->
            val selected = chosen[question.id]
            ReviewedItem(
                question = question,
                selectedIndex = selected,
                isCorrect = selected == question.correctIndex,
                evidence = evidenceOf(question.sourceCharStart, question.sourceCharEnd, passage),
            )
        }
        val scoring = items.filterNot { it.question.isTrap }
        val retention = scored.step.delayBucket.isDelayed
        return ComprehensionUiState.Reviewed(
            items = items,
            result = if (retention) {
                null
            } else {
                BlockResult(
                    achievedWpm = reading.achievedWpm,
                    comprehension = scored.comprehension,
                    effectiveWpm = scored.effectiveWpm,
                    scoreFormulaId = scored.scoreFormulaId,
                    wordsPresented = reading.wordsPresented,
                    activeMillis = reading.activeMillis,
                )
            },
            trapFailed = scored.comprehension?.trapFailed == true,
            step = StepContext(
                retention = retention,
                delayMinutes = scored.delay?.let(::wholeMinutes),
                paired = reading.isPaired,
                retentionUnmeasured = retentionUnmeasured(scored.step),
            ),
            tally = Tally(correct = scoring.count { it.isCorrect }, scoring = scoring.size),
        )
    }

    /**
     * El **pasaje que se leyó** —el cuerpo del trozo de la lectura, no el texto entero— para la evidencia de
     * cada pregunta; null si no se puede leer. Es el trozo del que se generaron, así que es la cadena sobre
     * la que valen sus offsets ([passageOf]).
     *
     * Se lee **después** de guardar lo respondido, y un fallo aquí no debe esconder una corrección ya
     * guardada —el paso ya está hecho y el anfitrión sigue con el siguiente, así que no habría otra ocasión
     * de verla—: se enseña sin evidencia, y el fallo va al registro.
     */
    private suspend fun passageOf(segmentId: String): String? = runCatching { texts.passageOf(segmentId) }
        .onFailure { if (it is CancellationException) throw it }
        .onFailure { Log.w(TAG, "no se pudo leer el trozo $segmentId para la evidencia del paso $stepIndex", it) }
        .getOrNull()

    /**
     * Si [step] son unas inmediatas y su retención —el paso diferido que pregunta por la misma lectura— quedó
     * saltada, por qué; null si no.
     */
    private suspend fun retentionUnmeasured(step: SessionStepRecord): UnmeasuredReason? {
        if (step.delayBucket.isDelayed) return null
        val retention = sessions.stepsOf(sessionId).firstOrNull {
            it.kind == BlockKind.TEST &&
                it.stepIndex != step.stepIndex &&
                it.aboutStepIndex == step.aboutStepIndex &&
                it.delayBucket.isDelayed
        }
        return retention?.takeIf { it.status == StepStatus.SKIPPED }?.let { reasonOf(it.skipReason) }
    }

    /** El paso de lectura por el que pregunta [step]. */
    private suspend fun readingOf(step: SessionStepRecord): SessionStepRecord {
        val about = checkNotNull(step.aboutStepIndex) { "el paso ${step.stepIndex} de $sessionId no pregunta por nada" }
        return checkNotNull(sessions.step(sessionId, about)) { "la sesión $sessionId no tiene el paso $about" }
    }

    private companion object {
        const val TAG = "Lectio"

        /** Lo que cuenta la cabecera de la retención: el retraso real de [reading] a [now]. */
        fun contextOf(
            step: SessionStepRecord,
            reading: SessionStepRecord,
            now: Instant,
        ) = StepContext(
            retention = step.delayBucket.isDelayed,
            delayMinutes = reading.completedAt?.let { wholeMinutes(Duration.between(it, now)) },
            paired = reading.isPaired,
        )

        /** Los minutos enteros que han pasado: «hace 13 minutos» con 13 min 40 s, nunca un redondeo hacia arriba. */
        fun wholeMinutes(delay: Duration): Long = delay.toMinutes().coerceAtLeast(0)

        /** La lectura con su WPM y «sin medir» al lado (regla 2): lo que enseña un paso inmediato sin preguntas. */
        fun unmeasuredResultOf(reading: SessionStepRecord) = BlockResult(
            achievedWpm = reading.achievedWpm,
            comprehension = null,
            effectiveWpm = null,
            scoreFormulaId = ScoreFormula.NONE,
            wordsPresented = reading.wordsPresented,
            activeMillis = reading.activeMillis,
        )

        /** Cada motivo de «sin medir» del paso con su frase: los del cuestionario libre y los dos del reparto. */
        fun reasonOf(reason: StepUnmeasuredReason): UnmeasuredReason = when (reason) {
            StepUnmeasuredReason.SOURCE_INCOMPLETE -> UnmeasuredReason.BLOCK_INCOMPLETE
            StepUnmeasuredReason.RESERVED_TEXT -> UnmeasuredReason.RESERVED_TEXT
            StepUnmeasuredReason.NO_UNUSED_CURATED -> UnmeasuredReason.NO_UNUSED_CURATED
            StepUnmeasuredReason.CURATED_UNSIGNED -> UnmeasuredReason.CURATED_UNSIGNED
            StepUnmeasuredReason.NO_QUESTIONS -> UnmeasuredReason.NO_QUESTIONS
            StepUnmeasuredReason.NOT_ENOUGH_ITEMS -> UnmeasuredReason.NOT_ENOUGH_ITEMS
            StepUnmeasuredReason.SKIPPED_BY_READER -> UnmeasuredReason.SKIPPED
        }

        /** Por qué quedó saltado un paso de preguntas, con la frase de «sin medir» que le toca. */
        fun reasonOf(reason: StepSkipReason?): UnmeasuredReason = when (reason) {
            StepSkipReason.NOT_ENOUGH_ITEMS -> UnmeasuredReason.NOT_ENOUGH_ITEMS
            StepSkipReason.SOURCE_NOT_DONE -> UnmeasuredReason.BLOCK_INCOMPLETE
            StepSkipReason.SKIPPED_BY_READER -> UnmeasuredReason.SKIPPED
            StepSkipReason.NO_QUESTIONS, null -> UnmeasuredReason.NO_QUESTIONS
        }

        /** Unas preguntas diferidas —la retención— y no las inmediatas. */
        val DelayBucket?.isDelayed: Boolean get() = this != null && this != DelayBucket.IMMEDIATE

        /**
         * Una lectura del par (docs/07 §7.1): en los planes, los únicos pasos que leen palabra a palabra son
         * los dos del par, sin y con ORP.
         */
        val SessionStepRecord.isPaired: Boolean get() = kind == BlockKind.RSVP || kind == BlockKind.RSVP_ORP
    }
}

/**
 * El **cuerpo del trozo** [segmentId], que es el pasaje sobre el que valen los offsets de sus preguntas
 * (`GeneratedQuestion.sourceCharStart`): `texto.substring(charStart, charEnd)`, **sin `trim`**, que es la
 * cadena exacta que recibió el generador. null si el trozo ya no está.
 *
 * No es el texto entero. Los dos coinciden solo en el primer trozo —y en un texto curado, que se carga
 * como un trozo único que empieza en 0—, y en cualquier otro recortar sobre el texto entero cita un
 * pasaje que no se leyó (defecto D1 del emulador).
 */
internal suspend fun TextRepository.passageOf(segmentId: String): String? {
    val segment = segment(segmentId) ?: return null
    val content = content(segment.textId)
    val start = segment.charStart.coerceIn(0, content.length)
    val end = segment.charEnd.coerceIn(start, content.length)
    return content.substring(start, end)
}

/**
 * El tramo del **pasaje que se leyó** donde estaba la respuesta, para enseñarlo al corregir (docs/06
 * §2.2): lo usan el cuestionario libre y el de un paso. null en la idea principal y en la trampa, que no
 * tienen evidencia, y null si no se pudo leer el pasaje.
 *
 * [passage] es el cuerpo del trozo del que salieron las preguntas ([passageOf]), nunca el texto entero.
 */
internal fun evidenceOf(
    start: Int?,
    end: Int?,
    passage: String?,
): String? = if (start == null || end == null || passage == null) {
    null
} else {
    passage.substring(start.coerceIn(0, passage.length), end.coerceIn(0, passage.length))
        .trim()
        .ifBlank { null }
        ?.let(::abbreviated)
}

/**
 * Cuántos caracteres del tramo se enseñan antes de cortar con puntos suspensivos 🟦.
 *
 * El tramo de un ítem literal o de detalle es una frase o una palabra y cabe entero; el de un orden de
 * sucesos abarca todas las frases que ordena, y el de una idea principal del corpus puede señalar un
 * tramo largo: tres párrafos dentro de la tarjeta de una pregunta tapan la corrección entera, que es lo
 * que se vio en el emulador. La cifra deja pasar sin tocar cualquier frase corriente del corpus y corta
 * solo los tramos de varias frases.
 */
internal const val EVIDENCE_MAX_CHARS = 220

/**
 * El tramo acotado a [EVIDENCE_MAX_CHARS], cortado en el último espacio que quepa para no partir una
 * palabra, con puntos suspensivos: se sigue viendo el pasaje y se ve que sigue.
 */
private fun abbreviated(evidence: String): String {
    if (evidence.length <= EVIDENCE_MAX_CHARS) return evidence
    val cut = evidence.take(EVIDENCE_MAX_CHARS)
    val boundary = cut.lastIndexOf(' ')
    val kept = if (boundary > 0) cut.take(boundary) else cut
    return kept.trimEnd { it.isWhitespace() || it == ',' || it == ';' || it == ':' } + ELLIPSIS
}

/** Un solo carácter, no tres puntos: así el corte cuenta lo mismo en cualquier fuente. */
private const val ELLIPSIS = "…"
