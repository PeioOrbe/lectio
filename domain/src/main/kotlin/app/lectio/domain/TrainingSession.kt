package app.lectio.domain

import app.lectio.core.model.BlockKind
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.DrillType
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepSkipReason
import app.lectio.core.model.StepStatus
import java.time.Clock
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/*
 * Una sesión con plan de principio a fin (docs/07 §7.1 y docs/02 §4): empezarla con todos sus
 * pasos, saber cuál toca, marcar el calentamiento y cerrarla, terminada o a medias. Lo usa el
 * anfitrión de la sesión (`TrainingSession`, en :feature:profile), que pregunta por el paso siguiente y
 * navega a él; cada pantalla de paso escribe su paso y vuelve.
 */

/**
 * Empieza una sesión con plan: la sesión y **todos** sus pasos, `PENDING`, en una transacción
 * ([SessionRepository.createWithSteps]); el plan no cambia después (docs/07 §7.1).
 *
 * La fila de la sesión es la del programa de niveles: `planKind` el del plan, modo `ADAPTIVE` —la
 * sesión compuesta, cuyos pasos llevan cada uno su modo (docs/03 §2.2)—, `plannedBy = LEVEL_PROGRAM`
 * con el nivel del plan, y como género y dificultad del texto, configuración, WPM de partida y **papel**
 * los del **paso del nivel**, que son los «principales» de la sesión. El dispositivo se registra como en
 * [SessionLifecycle.start]. Devuelve el id de la sesión.
 *
 * **La línea base** (`planKind = BASELINE`, docs/07 §6.2) nace igual, con tres diferencias:
 * `plannedBy = BASELINE` —que es lo que la deja fuera de la curva del adaptativo y de los niveles
 * (`feedsCurve`, `countsForLevelIn`)—, **sin nivel** (`levelId` nulo: se mide antes de entrenar, docs/10
 * §83b) y sin WPM pedido, porque lee el modo 1 y ahí el ritmo lo pone quien lee. Como no tiene paso del
 * nivel, lo «principal» sale de su primera lectura ([TrainingPlan.Ready.principal]).
 *
 * **La fila no nombra texto ni trozo** (`textId` y `segmentId` nulos; revisión de la tarea D1a): los
 * nombran sus pasos, que leen varios. Si nombrara los del paso del nivel, las guardas de la biblioteca
 * —que miran las filas de sesión además de los pasos— protegerían ese texto para siempre aunque la sesión
 * se abandonara antes de leerlo: ni se podría borrar ni volver a trocear, justo lo que evita la regla de
 * los pasos que no empezaron. Quien enseñe el texto de una sesión con plan lo saca de su paso `forLevel`.
 * Por lo mismo, lo que lee las filas de sesión como lecturas de un texto tiene que tratar aparte las que
 * tienen plan (`planKind != READING`) o leer sus pasos: la tarjeta «Retomar» del inicio no sale para
 * ellas —pide `textId`—, así que el anfitrión de la sesión tiene que ofrecer la suya; y las estadísticas
 * por modo las agruparían en `ADAPTIVE` con el WPM de una lectura del modo 5, que no entra en la media
 * del modo 5 (G90).
 *
 * **El papel** es el del paso del nivel y no `STANDARD` fijo (revisión de la tarea D1a): la fila lleva el
 * WPM de ese paso —el del sondeo, si lo es— y al cerrarse su comprensión ([closedWithSteps]), y
 * `countsForLevel` mira el papel de la fila. Con `STANDARD`, la comprensión de una lectura hecha adrede
 * por encima de la sostenible contaba para desbloquear el nivel, y docs/07 §6 dice que un sondeo no
 * cuenta. Cuando los niveles cuenten por el paso `forLevel` (tarea D2), lo que cuenta es el papel y la
 * exclusión **del paso**: la de la fila es la de toda la sesión, y un campo visual con el timing
 * inválido dejaría fuera una medida válida del paso del nivel.
 *
 * **Empezar dos veces el mismo plan** —un doble toque en «Empezar»— devuelve la sesión del primero: si
 * hay una sesión con plan abierta de la misma clase, empezada dentro de la ventana de retomar
 * ([SessionLifecycle.RESUME_WINDOW]) con la versión de la app de ahora, cuyos pasos son, todavía sin tocar,
 * los de ese plan, es esa (revisión de la tarea D1a). Una más antigua no se reaprovecha: caducaría a media
 * sesión; ni una de otra versión, que no se retoma (`SessionLifecycle.closeExpired`). Las llamadas
 * se atienden de una en una, con un cerrojo, así que el segundo toque la encuentra aunque llegue
 * mientras el primero escribe; para eso la instancia tiene que ser una sola en la app. Sin esto
 * quedaban dos sesiones abiertas: la segunda protegía sus textos hasta caducar, sumaba al perfil una
 * sesión que nadie hizo y movía los contadores que ordenan el par y hacen rotar la corta.
 */
class StartTrainingSession(
    private val sessions: SessionRepository,
    private val clock: Clock,
    private val ids: IdSource,
) {
    private val starting = Mutex()

    suspend operator fun invoke(
        plan: TrainingPlan.Ready,
        device: DeviceContext,
    ): String = starting.withLock { alreadyStarted(plan, device) ?: start(plan, device) }

    /**
     * La sesión abierta de [plan], si se acaba de empezar, con la versión de la app de ahora, y ninguno de
     * sus pasos se ha tocado. Una de otra versión no es el mismo toque: la cerrará el anfitrión
     * ([SessionLifecycle.closeExpired]) antes de dejar hacer nada en ella.
     */
    private suspend fun alreadyStarted(
        plan: TrainingPlan.Ready,
        device: DeviceContext,
    ): String? {
        val since = clock.instant().minus(SessionLifecycle.RESUME_WINDOW)
        return sessions.observeAll().first()
            .filter {
                it.isOpen &&
                    it.planKind == plan.kind &&
                    !it.startedAt.isBefore(since) &&
                    it.appVersionCode == device.appVersionCode
            }
            .firstOrNull { open -> sessions.stepsOf(open.id) == plan.steps.map { it.toRecord(open.id) } }
            ?.id
    }

    private suspend fun start(
        plan: TrainingPlan.Ready,
        device: DeviceContext,
    ): String {
        val baseline = plan.kind == SessionPlanKind.BASELINE
        val principal = plan.principal
        val reading = checkNotNull(principal.reading)
        val session = SessionOpening(
            mode = ReadingMode.ADAPTIVE,
            text = reading.text,
            segmentId = null,
            config = principal.config,
            // la línea base lee el modo 1, sin ritmo impuesto: nadie pide velocidad, como en su lectura
            // libre (`FreeConventional`). En la completa y en la corta el paso del nivel la trae del plan.
            initialWpm = principal.targetWpm
                ?: if (baseline) NO_REQUESTED_SPEED else error("el paso del nivel lee con un WPM del plan"),
            origin = if (baseline) SessionOrigin.BASELINE else SessionOrigin.LEVEL_PROGRAM,
            role = principal.role,
            // la línea base no es del programa y no cuenta para ningún nivel (docs/10 §83b): sin nivel
            levelId = plan.level.id.takeUnless { baseline },
            planKind = plan.kind,
        ).record(ids.newId(), clock.instant(), device)
        sessions.createWithSteps(session, plan.steps.map { it.toRecord(session.id) })
        return session.id
    }

    private companion object {
        /** Sin ritmo impuesto no hay velocidad pedida: 0, como en la lectura libre del modo 1. */
        const val NO_REQUESTED_SPEED = 0
    }
}

/**
 * A dónde lleva un paso pendiente: qué pantalla lo hace. [step] es el paso tal como está guardado, con
 * su configuración, su texto y su WPM; [total] es cuántos pasos tiene el plan, para «3 de 11».
 */
sealed interface StepDestination {
    val step: SessionStepRecord
    val total: Int

    /** El calentamiento visual (docs/10 §120 b+d, §121d): se hace o se salta, y se marca con [CompleteWarmup]. */
    data class Warmup(
        override val step: SessionStepRecord,
        override val total: Int,
    ) : StepDestination

    /** Una lectura, en su modo, de su texto y su trozo; con fragmentos guardados, sigue en su palabra. */
    data class Reading(
        override val step: SessionStepRecord,
        override val total: Int,
    ) : StepDestination {
        val textId: String get() = checkNotNull(step.textId)
        val segmentId: String get() = checkNotNull(step.segmentId)
        val mode: ReadingMode get() = step.mode
    }

    /** Un ejercicio, de su tipo: empieza de nuevo si se interrumpió (sus datos se guardan al terminar). */
    data class Drill(
        override val step: SessionStepRecord,
        override val total: Int,
    ) : StepDestination {
        val drillType: DrillType get() = checkNotNull(step.drillType)
    }

    /** Unas preguntas sobre una lectura anterior: si ya se prepararon, las mismas (`questionIds`). */
    data class Questions(
        override val step: SessionStepRecord,
        override val total: Int,
    ) : StepDestination {
        val aboutStepIndex: Int get() = checkNotNull(step.aboutStepIndex)
        val delayBucket: DelayBucket get() = checkNotNull(step.delayBucket)
        val questionCount: Int get() = checkNotNull(step.questionCount)
    }

    companion object {
        /**
         * La pantalla de [step]: el calentamiento y las preguntas por su tipo; un ejercicio por llevar
         * [SessionStepRecord.drillType]; una lectura por nombrar un texto, que solo lo nombran los pasos
         * que leen.
         */
        fun of(
            step: SessionStepRecord,
            total: Int,
        ): StepDestination = when {
            step.kind == BlockKind.WARMUP -> Warmup(step, total)
            step.kind == BlockKind.TEST -> Questions(step, total)
            step.drillType != null -> Drill(step, total)
            step.textId != null -> Reading(step, total)
            else -> error("el paso ${step.stepIndex} de ${step.sessionId} (${step.kind}) no dice qué hacer")
        }
    }
}

/** Lo que queda de una sesión con plan. */
sealed interface NextStepResult {
    /** Toca [destination]: el primer paso `PENDING`. */
    data class Next(val destination: StepDestination) : NextStepResult

    /** No queda ningún paso pendiente: se cierra con [FinishTrainingSession] y se va a la fatiga. */
    data object AllDone : NextStepResult

    /** La sesión ya está cerrada —terminada, abandonada o caducada— o no existe: no hay nada que seguir. */
    data object Closed : NextStepResult
}

/**
 * El paso que toca en una sesión con plan: el primero `PENDING`, por `stepIndex`, o que ya no queda
 * ninguno (docs/02 §4). Solo lee. Retomar una sesión con plan es esto mismo: sigue por su
 * primer paso pendiente, sea una lectura a medias o unas preguntas ya preparadas.
 */
class NextStep(private val sessions: SessionRepository) {
    suspend operator fun invoke(sessionId: String): NextStepResult {
        val session = sessions.get(sessionId)
        if (session == null || !session.isOpen) return NextStepResult.Closed
        val steps = sessions.stepsOf(sessionId)
        return steps.firstOrNull { it.status == StepStatus.PENDING }
            ?.let { NextStepResult.Next(StepDestination.of(it, steps.size)) }
            ?: NextStepResult.AllDone
    }
}

/**
 * Marca el calentamiento: `DONE` si se hizo, `SKIPPED` con su motivo si se saltó (docs/10 §120d: «el
 * salto queda registrado»). Su final cuenta como actividad para retomar (docs/10 §103).
 *
 * Devuelve false sin escribir nada si el paso ya no está pendiente —marcarlo dos veces no cambia el
 * primero— o si la sesión ya se cerró. Falla si el paso no existe o no es un calentamiento.
 */
class CompleteWarmup(
    private val sessions: SessionRepository,
    private val clock: Clock,
) {
    /**
     * @param startedAt cuándo empezó la guía, en reloj de pared; sin él, el instante de marcarlo. Un
     *   calentamiento saltado no empezó y no lo lleva.
     */
    suspend operator fun invoke(
        sessionId: String,
        stepIndex: Int,
        skipped: Boolean,
        startedAt: Instant? = null,
    ): Boolean {
        val step = requireNotNull(sessions.step(sessionId, stepIndex)) { "no existe el paso $stepIndex de $sessionId" }
        require(step.kind == BlockKind.WARMUP) { "el paso $stepIndex de $sessionId no es un calentamiento" }
        val open = sessions.get(sessionId)?.isOpen == true
        if (!open || step.status != StepStatus.PENDING) return false
        val now = clock.instant()
        sessions.updateStep(
            if (skipped) {
                step.copy(status = StepStatus.SKIPPED, skipReason = StepSkipReason.SKIPPED_BY_READER, completedAt = now)
            } else {
                step.copy(status = StepStatus.DONE, startedAt = startedAt ?: now, completedAt = now, completed = true)
            },
        )
        return true
    }
}

/**
 * Cierra una sesión con plan terminada: cuando no le queda ningún paso `PENDING` (docs/02
 * §4), por [SessionLifecycle.finish], que suma la sesión al perfil una sola vez y saca su fila de sus
 * pasos ([closedWithSteps]). Es completa si ningún paso quedó abandonado ([abandonedIn]).
 *
 * Una sesión ya cerrada se devuelve tal cual: repetir el cierre —el proceso murió entre el cierre y la
 * fatiga— no cambia su final ni vuelve a sumar. Falla si todavía queda algún paso pendiente, o si no es
 * una sesión con plan.
 */
class FinishTrainingSession(
    private val sessions: SessionRepository,
    private val lifecycle: SessionLifecycle,
) {
    suspend operator fun invoke(sessionId: String): SessionRecord {
        val session = requireNotNull(sessions.get(sessionId)) { "no existe la sesión $sessionId" }
        require(session.planKind != SessionPlanKind.READING) { "la sesión $sessionId no tiene plan" }
        if (!session.isOpen) return session
        val steps = sessions.stepsOf(sessionId)
        val pending = steps.filter { it.status == StepStatus.PENDING }.map { it.stepIndex }
        check(pending.isEmpty()) { "a la sesión $sessionId le quedan pasos pendientes: $pending" }
        return lifecycle.finish(session, completed = abandonedIn(steps).isEmpty())
    }
}

/**
 * Abandona una sesión con plan a mitad: la cierra como incompleta (docs/02 §4), por
 * [SessionLifecycle.finish] —o completa, si en realidad no le quedaba ningún paso por hacer, que lo
 * deciden sus pasos—. Lo hecho se conserva —sus pasos se quedan como están— y los pasos ya
 * medidos cuentan cada uno con su propia exclusión (§5); los pendientes no se leerán nunca, y como su
 * sesión ya no está abierta dejan de proteger su texto. Una ya cerrada se devuelve tal cual; null si no
 * existe.
 */
class AbandonTrainingSession(
    private val sessions: SessionRepository,
    private val lifecycle: SessionLifecycle,
) {
    suspend operator fun invoke(sessionId: String): SessionRecord? {
        val session = sessions.get(sessionId) ?: return null
        return if (session.isOpen) lifecycle.finish(session, completed = false) else session
    }
}

/**
 * Los pasos abandonados de un plan: los que se quedaron pendientes, y los que leen o hacen un ejercicio
 * y no llegaron al final —una lectura con un salto hacia delante (G18), un ejercicio a medias, o uno de
 * ellos saltado—. El calentamiento saltado no es un abandono (se puede saltar, docs/10 §120d), ni unas
 * preguntas saltadas porque no había qué preguntar: lo que hizo quien entrena está entero.
 */
internal fun abandonedIn(steps: List<SessionStepRecord>): List<SessionStepRecord> = steps.filter { step ->
    val doesWork = step.textId != null || step.drillType != null
    step.status == StepStatus.PENDING || (doesWork && !(step.status == StepStatus.DONE && step.completed))
}

/**
 * La fila de una sesión con plan al cerrarse en [endedAt], sacada de sus [steps]: hasta el cierre la
 * fila no sabe nada de ellos, que los escribe cada pantalla por su lado.
 *
 * - **Lo que se suma** —lo que el perfil acumula y lo que dura la sesión—: palabras, caracteres, sílabas,
 *   tiempo activo, tiempo nominal y retrocesos de todos los pasos.
 * - **Lo que no se suma**: la velocidad y la comprensión. Con modos distintos en una sesión, una media
 *   de WPM no describe ninguno (G90), así que la fila lleva los del **paso del nivel**, que es su paso
 *   «principal» —el género de su texto, su configuración y su papel ya lo eran—: su WPM nominal y el
 *   conseguido, su comprensión en las dos escalas, su velocidad efectiva y su fórmula. Así la velocidad
 *   de la fila va siempre con la comprensión de la misma lectura (CLAUDE.md, regla 2). Si el paso del
 *   nivel no se leyó, WPM 0 y comprensión «sin medir»; el nominal se queda en el de partida. Lo de cada
 *   paso, en sus pasos. Una **línea base** no tiene paso del nivel y cae en ese mismo caso a propósito:
 *   son dos lecturas de dos textos, y ninguna de las dos es «la» de la sesión; su resultado vive en sus
 *   pasos y lo junta [measuredBaselineOf].
 * - **La validez**: el timing vale si vale en todos los pasos; la extracción es mala si lo es la de algún
 *   texto de los que lee; el jitter es el mayor de los pasos. La exclusión, con la regla de siempre
 *   ([withExclusion]); [readInPagesBefore], la sexta causa (G676), la deduce quien cierra de sus pasos y vale
 *   si alguna de sus lecturas se había leído antes en páginas, igual que la mala extracción de cualquiera.
 */
internal fun SessionRecord.closedWithSteps(
    steps: List<SessionStepRecord>,
    endedAt: Instant,
    completed: Boolean,
    readInPagesBefore: Boolean,
): SessionRecord {
    val principal = steps.firstOrNull { it.forLevel }
    return copy(
        endedAt = endedAt,
        completed = completed,
        wordsPresented = steps.sumOf { it.wordsPresented },
        charsPresented = steps.sumOf { it.charsPresented },
        syllablesPresented = steps.sumOf { it.syllablesPresented },
        activeMillis = steps.sumOf { it.activeMillis },
        nominalMillis = steps.sumOf { it.nominalMillis },
        backtrackCount = steps.sumOf { it.backtrackCount },
        nominalWpm = principal?.nominalWpm?.takeIf { it > 0 } ?: nominalWpm,
        achievedWpm = principal?.achievedWpm ?: 0.0,
        comprehension = principal?.comprehension,
        comprehensionCorrected = principal?.comprehensionCorrected,
        effectiveWpm = principal?.effectiveWpm,
        scoreFormulaId = principal?.scoreFormulaId ?: SessionLifecycle.NO_SCORE,
        timingValid = timingValid && steps.all { it.timingValid },
        timingJitterP95Nanos = maxOf(timingJitterP95Nanos, steps.maxOfOrNull { it.timingJitterP95Nanos } ?: 0L),
        extractionQualityLow = extractionQualityLow || steps.any { it.textId != null && it.extractionQualityLow },
    ).withExclusion(readInPagesBefore)
}
