package app.lectio.domain

import app.lectio.core.model.AdaptiveBucket
import app.lectio.core.model.AdaptiveUpdateRecord
import app.lectio.core.model.FatigueReportRecord
import app.lectio.core.model.LevelProgressRecord
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.UserProfileRecord
import app.lectio.engine.adaptive.AdaptiveConfig
import app.lectio.engine.adaptive.AdaptiveController
import app.lectio.engine.adaptive.AdaptiveOutcome
import app.lectio.engine.adaptive.Adjustment
import app.lectio.engine.adaptive.BucketHistory
import app.lectio.engine.adaptive.FatigueAdvice
import app.lectio.engine.adaptive.LevelProgression
import app.lectio.engine.adaptive.LevelTable
import app.lectio.engine.adaptive.LevelVerdict
import app.lectio.engine.adaptive.Observation
import app.lectio.engine.adaptive.SessionReport
import java.time.Clock
import java.time.Instant
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.first

/**
 * Lo que cerrar una sesión deja para el resumen (docs/07 §7.4): el ajuste explicado, el estado del
 * nivel si la sesión era del programa y el perfil al día.
 *
 * @property adjustment `null` si la sesión no tiene bucket —su modo no tiene familia (docs/10
 *   §92b)— y por tanto ningún adaptativo la leyó. La sesión sigue contando para el perfil.
 * @property level `null` si la sesión no la planificó el programa de niveles.
 */
data class SessionOutcome(
    val adjustment: Adjustment?,
    val level: LevelOutcome?,
    val profile: UserProfileRecord,
)

/**
 * Dónde queda el nivel tras contar esta sesión (docs/07 §6).
 *
 * @property verdict lo que dice el criterio del nivel: cuántas sesiones cuentan, qué falta y si se
 *   propone bajar. Proponer es todo lo que hace (docs/10 §91b): bajar lo decide el lector con
 *   [ChangeCurrentLevel].
 * @property progress la fila del nivel ya actualizada.
 * @property unlockedLevelId el nivel que **esta** sesión desbloqueó, si desbloqueó alguno. Si el
 *   nivel era el vigente, [SessionOutcome.profile] ya lleva el siguiente.
 */
data class LevelOutcome(
    val levelId: Int,
    val verdict: LevelVerdict,
    val progress: LevelProgressRecord,
    val unlockedLevelId: Int?,
)

/**
 * El caso de uso central del adaptativo (docs/02 §2.2, docs/04 §6): al cerrar una sesión, pasa lo
 * que dejó por el controlador de su bucket, guarda el estado nuevo y el ajuste como registro, y
 * mantiene el nivel y el perfil.
 *
 * Es **idempotente**: si la sesión ya dejó su ajuste en el bucket (`adaptive_update` lo garantiza
 * con su índice único), devuelve el guardado sin recalcular nada, y la pantalla puede volver a
 * pedirlo tras una muerte del proceso. El estado del bucket y el ajuste se escriben **en una sola
 * transacción** ([AdaptiveRepository.commit]): sueltos, una muerte entre las dos escrituras dejaba
 * el estado avanzado sin ajuste, `updateOf` no encontraba nada y el siguiente cierre aplicaba la
 * misma sesión otra vez sobre él, con `observationCount`, las rachas y el objetivo movidos dos
 * veces por una sesión, en silencio y sin arreglo posible. Los pasos que quedan después —los
 * máximos del perfil y el nivel— son idempotentes por construcción: máximos y fechas que solo se
 * escriben si faltan. Lo que no hay es transacción entre repositorios: si el proceso muere entre el
 * registro y el perfil, la racha de fatiga de esa sesión no se recupera.
 *
 * **La fatiga de la sesión tiene que estar guardada antes de invocarlo** (`FatigueRepository.save`):
 * en docs/07 §7.1 el bloque 10 es la fatiga y el 11 el resumen con el ajuste, y ese orden no es
 * decorativo. El informe entra congelado en el ajuste —la racha, el tope y el consejo salen de él—,
 * y la decisión no se rehace después: el índice único de `adaptive_update` hace que una segunda
 * llamada devuelva lo guardado. Invocarlo antes de guardar la fatiga deja un ajuste sin la fatiga
 * de su sesión para siempre.
 *
 * Lo que entra al controlador, y de dónde sale:
 * - **El estado del bucket**, o uno de partida ([initialAdaptiveState]) si no lo hay; en los dos
 *   casos con la racha de fatiga del perfil, que es de la persona y no del bucket.
 * - **La configuración** con el `minWpm` de los ajustes de hoy, que el snapshot no congela, y sin
 *   sondeos en la página libre ([adaptiveConfigOf]).
 * - **La observación** de la sesión ([SessionObservations]), o ninguna si no se midió, quedó fuera
 *   del análisis o su origen no alimenta la curva ([feedsCurve]: línea base, experimento,
 *   transferencia): entonces el motivo es `NOT_MEASURED`, pero la sesión pasa igual por el
 *   controlador, porque su fatiga cuenta.
 * - **El historial** ([history]): las últimas *K* observaciones **que el controlador vio** —las
 *   sesiones con ajuste observado en el bucket— con la de esta sesión al final; la serie de
 *   velocidades sostenibles, en orden; y los informes de fatiga recientes con el de esta sesión al
 *   final si existe.
 *
 * La observación es la de una sesión de **un solo bloque**: la capa F traerá varios.
 */
@Suppress("LongParameterList") // los seis puertos que el cierre toca, cada uno con su nombre, más reloj e ids
class ApplySessionOutcome(
    private val sessions: SessionRepository,
    private val questions: QuestionRepository,
    private val adaptive: AdaptiveRepository,
    private val fatigue: FatigueRepository,
    private val levels: LevelRepository,
    private val profiles: ProfileRepository,
    private val settings: SettingsRepository,
    private val clock: Clock,
    private val ids: IdSource,
    levelTable: LevelTable = LevelTable(),
) {
    private val observations = SessionObservations(questions)
    private val progression = LevelProgression(levelTable)

    /** Falla si la sesión no existe o sigue abierta: el adaptativo lee sesiones cerradas. */
    suspend operator fun invoke(sessionId: String): SessionOutcome {
        val session = requireNotNull(sessions.get(sessionId)) { "no hay sesión $sessionId" }
        check(!session.isOpen) { "la sesión $sessionId sigue abierta: el adaptativo lee sesiones cerradas" }
        val profile = profiles.get(session.profileId)
            ?: error("el perfil ${session.profileId} no tiene fila: la base no se sembró (docs/03 §2.8)")
        val prefs = settings.preferences.first()
        val now = clock.instant()

        val step = session.adaptiveBucket()?.let { adaptiveStep(session, it, profile, prefs, now) }
        val withStreak = step?.fatigueStreak?.let { profile.copy(fatigueStreak = it) } ?: profile
        val withMaxima = if (session.isMeasuredForAnalysis) withStreak.withMaxima(session) else withStreak
        val (level, updated) =
            levelStep(session, step?.adjustment?.sustainable?.wpm, withMaxima, step?.recordedAt ?: now)
        if (updated != profile) profiles.update(updated)
        return SessionOutcome(step?.adjustment, level, updated)
    }

    /** Lo que dejó el controlador; [fatigueStreak] es `null` cuando el ajuste ya estaba guardado y no se recalculó. */
    private class AdaptiveStep(
        val adjustment: Adjustment,
        val recordedAt: Instant,
        val fatigueStreak: Int?,
    )

    private suspend fun adaptiveStep(
        session: SessionRecord,
        bucket: AdaptiveBucket,
        profile: UserProfileRecord,
        prefs: UserPreferences,
        now: Instant,
    ): AdaptiveStep {
        adaptive.updateOf(session.id, bucket)?.let { return AdaptiveStep(it.toAdjustment(), it.recordedAt, null) }
        val config = adaptiveConfigOf(prefs, bucket.modeFamily)
        val state = (
            adaptive.get(bucket)?.toEngine(profile.fatigueStreak)
                ?: initialAdaptiveState(profile, prefs, session.config.comprehensionTarget, config)
            ).copy(fatigueStreak = profile.fatigueStreak)
        val observation = observations.of(session, bucket.modeFamily)
        val own = fatigue.get(session.id)
        val report = SessionReport(
            snapshot = session.config,
            observations = listOfNotNull(observation),
            comprehensionRaw = observation?.let { session.comprehension },
            fatigue = own?.toSample(),
        )
        val history = history(session, bucket, config, observation, own)
        val outcome = AdaptiveController(config).update(state, report, history)
        adaptive.commit(outcome.state.toRecord(bucket, now), updateRecord(session, bucket, observation, outcome, now))
        return AdaptiveStep(outcome.adjustment, now, outcome.state.fatigueStreak)
    }

    /**
     * Lo que el bucket recuerda, en la forma que el controlador exige: la observación nueva al final
     * y solo una vez, la serie de sostenibles en orden y el informe de fatiga de la sesión el último.
     *
     * El historial del bucket es **lo que el controlador vio**: las sesiones que dejaron ajuste con
     * observación en él (`observedUpdatesOf`), en el orden en que lo dejaron. No todas las medidas
     * del bucket: las cerradas antes de que existiera el adaptativo —las de la fase 3 en una base
     * anterior a la v6— no pasaron por él, y contarlas aquí y no en `observationCount` hacía que el
     * primer cierre dijera «curva» con una observación y el siguiente sin medir dijera «reglas».
     * `ReconstructAdaptiveState` repite ese mismo conjunto; si esto cambia, aquello también.
     *
     * La ventana de la meseta cuenta **sesiones con velocidad sostenible**, no filas: la regresión de
     * docs/04 §6.5 va sobre la sostenible de las últimas ocho, y una sesión sin medir, con la curva
     * aún por activar o con el objetivo inalcanzable no tiene sostenible ni ocupa sitio en ellas
     * (`sustainableUpdatesOf`). La de esta sesión la añade el controlador.
     *
     * La fatiga es la que había al cerrar [session] ([recentFatigueAt]), no la de hoy: aplicada
     * tarde, los informes de las sesiones posteriores ya están guardados y no cuentan para ella.
     */
    private suspend fun history(
        session: SessionRecord,
        bucket: AdaptiveBucket,
        config: AdaptiveConfig,
        observation: Observation?,
        own: FatigueReportRecord?,
    ): BucketHistory {
        // la sesión que se cierra no está entre las vistas: si hubiera dejado ajuste, no se habría recalculado
        val seen = adaptive.observedUpdatesOf(bucket, config.window).asReversed()
        val measured = sessions.measuredForAnalysis().associateBy { it.id }
        val previous = seen
            .mapNotNull { measured[it.sessionId] }
            .mapNotNull { observations.of(it, bucket.modeFamily) }
        val sustainables = adaptive.sustainableUpdatesOf(bucket, config.plateauWindow).asReversed()
            .mapNotNull { it.sustainableWpm }
        // cerrada, así que tiene corte: su informe o su cierre
        val cutoff = checkNotNull(fatigueCutoff(session, own)) { "la sesión ${session.id} sigue abierta" }
        val recent = recentFatigueAt(fatigue.latest(FATIGUE_HISTORY, upTo = cutoff), session, own)
        return BucketHistory(
            observations = (previous + listOfNotNull(observation)).takeLast(config.window),
            sustainableWpms = sustainables,
            fatigue = fatigueSamples(recent, own),
        )
    }

    private fun updateRecord(
        session: SessionRecord,
        bucket: AdaptiveBucket,
        observation: Observation?,
        outcome: AdaptiveOutcome,
        now: Instant,
    ): AdaptiveUpdateRecord {
        val adjustment = outcome.adjustment
        val state = outcome.state
        return AdaptiveUpdateRecord(
            id = ids.newId(),
            sessionId = session.id,
            bucket = bucket,
            observedWpm = observation?.wpm,
            observedComprehensionRaw = observation?.let { session.comprehension },
            observedComprehensionCorrected = observation?.comprehensionCorrected,
            observationWeight = observation?.weight ?: 0.0,
            reason = adjustment.reason.name,
            targetBefore = adjustment.targetBefore,
            targetAfter = adjustment.targetAfter,
            sustainableWpm = adjustment.sustainable?.wpm,
            sustainableWpmError = adjustment.sustainable?.error,
            fitConfidence = state.fitConfidence,
            observationCount = state.observationCount,
            curveActive = adjustment.curveActive,
            plateauDetected = state.plateauDetected,
            probeNext = adjustment.probeNext,
            probeWpm = adjustment.probeWpm,
            fatigueAdvice = listOfNotNull(adjustment.fatigueAdvice.takeIf { it != FatigueAdvice.NONE }?.name),
            plateauAdvice = adjustment.plateauAdvice.map(PlateauAdviceNames::encode),
            recordedAt = now,
        )
    }

    /**
     * El nivel, solo si la sesión la planificó el programa (docs/07 §6): cuentan sus sesiones
     * medidas y dentro del análisis, sin los sondeos —un sondeo lee por encima del techo a
     * propósito y no mide el nivel—, y el criterio decide. Desbloquear abre el siguiente, cierra
     * este y sube el nivel vigente del perfil si era este; **nunca baja solo** (docs/10 §91b).
     *
     * Sube el vigente **solo la sesión que abre el siguiente**, no cualquiera que lo encuentre ya
     * abierto: las sesiones que cuentan son todas las acumuladas del nivel, así que el criterio, una
     * vez alcanzado, lo está para siempre, y quien bajó a un nivel ya superado (docs/07 §6 «Se puede
     * bajar», docs/10 §91b) volvía a subir con su primera sesión en él, fuera cual fuera su
     * resultado y sin que el resumen lo dijera. Ahora se queda hasta que suba a mano con
     * [ChangeCurrentLevel]. Decidido en la revisión del dominio (fase 5): para volver a subir tras
     * bajar no se exige repetir el criterio; el nivel superado sigue superado.
     *
     * Las sesiones con nivel las abre «Entrenar» (`PlanProgramSession` y el lector con `levelId`,
     * capa E): las que cuentan son las de [countsForLevel], el mismo filtro que lee la pantalla de
     * niveles (`ObserveLevelStatus`), para que el resumen y el perfil digan lo mismo del mismo nivel.
     *
     * TODO (fase 8): el nivel 7 pide además una prueba de transferencia superada (docs/07 §6) y
     * aquí entra siempre como no superada; hará falta un puerto `transferTests()` sobre las
     * sesiones `TRANSFER_TEST` (docs/08 §4). Hasta entonces el veredicto lo dice (`transferMissing`)
     * y el nivel 8 no se abre.
     */
    private suspend fun levelStep(
        session: SessionRecord,
        sustainableWpm: Int?,
        profile: UserProfileRecord,
        at: Instant,
    ): Pair<LevelOutcome?, UserProfileRecord> {
        val levelId = session.levelId
        if (session.plannedBy != SessionOrigin.LEVEL_PROGRAM || levelId == null) return null to profile
        val counted = sessions.ofLevel(levelId).filter { it.countsForLevel }
        val verdict = progression.evaluate(
            levelId = levelId,
            sessions = counted.toLevelSessions(),
            transferTestPassed = TRANSFER_TEST_PASSED,
        )
        val stored = levels.get(levelId)
            ?: error("el nivel $levelId no tiene fila: la base no se sembró (docs/03 §2.8)")
        val nextId = levelId + 1
        val opened = if (verdict.unlockNext) openNext(nextId, at) else null
        val completed = opened != null
        val progress = stored.counting(counted, sustainableWpm)
            .let { if (completed && it.completedAt == null) it.copy(completedAt = at) else it }
        if (progress != stored) levels.update(progress)
        val updatedProfile = if (opened?.byThisCall == true && profile.currentLevel == levelId) {
            profile.copy(currentLevel = nextId)
        } else {
            profile
        }
        return LevelOutcome(levelId, verdict, progress, nextId.takeIf { opened?.at == at }) to updatedProfile
    }

    /**
     * Cuándo quedó abierto un nivel y si lo abrió esta llamada. En el cierre que se repite, [at]
     * coincide con el instante guardado pero [byThisCall] es falso: [LevelOutcome.unlockedLevelId]
     * sigue diciendo que esta sesión lo abrió, y el perfil no se vuelve a mover.
     */
    private class Opened(
        val at: Instant,
        val byThisCall: Boolean,
    )

    /**
     * Abre el nivel [nextId] en [at] si existe y estaba cerrado, y dice cuándo quedó abierto: [at]
     * si lo abrió esta llamada o el cierre que se está repitiendo, otro instante si ya lo estaba,
     * `null` si no hay siguiente (el 9 no tiene final).
     */
    private suspend fun openNext(
        nextId: Int,
        at: Instant,
    ): Opened? {
        val next = levels.get(nextId) ?: return null
        val unlockedAt = next.unlockedAt
        if (unlockedAt == null) levels.update(next.copy(unlockedAt = at))
        return Opened(unlockedAt ?: at, byThisCall = unlockedAt == null)
    }

    /** La fila del nivel con las sesiones que cuentan y sus mejores marcas, que no bajan. */
    private fun LevelProgressRecord.counting(
        counted: List<SessionRecord>,
        sustainableWpm: Int?,
    ): LevelProgressRecord = copy(
        sessionsCompleted = counted.size,
        bestComprehension = listOfNotNull(bestComprehension, counted.maxOfOrNull { it.comprehension!! }).maxOrNull(),
        bestSustainableWpm = listOfNotNull(bestSustainableWpm, sustainableWpm).maxOrNull(),
    )

    /**
     * Los máximos del perfil (docs/03 §2.8), solo con una sesión medida y dentro del análisis: un
     * WPM sin su comprensión no es un resultado (CLAUDE.md, regla 2).
     */
    private fun UserProfileRecord.withMaxima(session: SessionRecord): UserProfileRecord {
        val comprehension = session.comprehension ?: return this
        return copy(
            maxWpmEverRecorded = maxOf(maxWpmEverRecorded, session.achievedWpm.roundToInt()),
            bestComprehension = maxOf(bestComprehension ?: comprehension, comprehension),
        )
    }
}
