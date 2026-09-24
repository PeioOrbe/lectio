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
 * veces por una sesión, en silencio y sin arreglo posible. Los pasos que quedan después se pueden
 * repetir: los máximos del perfil los toma la base con `MAX` y no bajan, y el nivel —su fila, la del
 * siguiente si esta sesión lo abre y el nivel vigente— va en una sola transacción
 * ([LevelRepository.commitProgress]), así que una muerte a mitad no deja el siguiente abierto con el
 * vigente sin subir. Lo que no hay es transacción entre el ajuste y el perfil: si el proceso muere
 * entre los dos, la racha de fatiga de esa sesión no se recupera.
 *
 * **El perfil se escribe por columnas** ([ProfileRepository]): la racha, los máximos y el nivel
 * vigente, cada uno solo lo suyo. El cierre de otra sesión (`SessionLifecycle.finish`) y el cambio de
 * nivel a mano ([ChangeCurrentLevel]) corren fuera del cerrojo del barrido, que en la primera pasada
 * de la v6 aplica meses de sesiones; con el perfil leído al empezar y reescrito entero al acabar,
 * lo que escribieran entretanto se perdía. [SessionOutcome.profile] es el que queda en la base.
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
        step?.fatigueStreak?.takeIf { it != profile.fatigueStreak }?.let { profiles.setFatigueStreak(profile.id, it) }
        if (session.isMeasuredForAnalysis) recordMaxima(profile, session)
        val sustainable = step?.takeIf { it.observed && session.countsForLevel }?.adjustment?.sustainable?.wpm
        val level = levelStep(session, sustainable, step?.recordedAt ?: now)
        val updated = profiles.get(session.profileId)
            ?: error("el perfil ${session.profileId} no tiene fila: la base no se sembró (docs/03 §2.8)")
        return SessionOutcome(step?.adjustment, level, updated)
    }

    /**
     * Lo que dejó el controlador; [fatigueStreak] es `null` cuando el ajuste ya estaba guardado y no
     * se recalculó, y [observed] dice si la sesión entró en la curva con una observación.
     */
    private class AdaptiveStep(
        val adjustment: Adjustment,
        val recordedAt: Instant,
        val fatigueStreak: Int?,
        val observed: Boolean,
    )

    private suspend fun adaptiveStep(
        session: SessionRecord,
        bucket: AdaptiveBucket,
        profile: UserProfileRecord,
        prefs: UserPreferences,
        now: Instant,
    ): AdaptiveStep {
        adaptive.updateOf(session.id, bucket)?.let { stored ->
            val observed = stored.observedWpm != null
            return AdaptiveStep(stored.toAdjustment(), stored.recordedAt, fatigueStreak = null, observed = observed)
        }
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
        return AdaptiveStep(outcome.adjustment, now, outcome.state.fatigueStreak, observed = observation != null)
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
     * Abrir el siguiente, la fila de este nivel y subir el vigente van **en una transacción**
     * ([LevelRepository.commitProgress]). Sueltas, una muerte del proceso tras abrir el siguiente
     * dejaba el vigente sin subir para siempre: el cierre que se repite encuentra el siguiente ya
     * abierto, y abrirlo es lo único que sube el vigente. Subir cuando el siguiente se abrió en
     * [at] y el perfil sigue en este nivel no era la salida: repetir el cierre tras una bajada
     * aceptada a mano volvería a subir al lector contra su decisión (docs/10 §91b, G101).
     *
     * Las sesiones con nivel las abre «Entrenar» (`PlanProgramSession` y el lector con `levelId`,
     * capa E): las que cuentan son las de [countsForLevel], el mismo filtro que lee la pantalla de
     * niveles (`ObserveLevelStatus`), para que el resumen y el perfil digan lo mismo del mismo nivel.
     * [sustainableWpm] es la de esta sesión solo si cuenta y dejó observación: la que arrastra un
     * ajuste sin medir o la de un sondeo no es «lo mejor que se hizo en el nivel».
     *
     * TODO (fase 8): el nivel 7 pide además una prueba de transferencia superada (docs/07 §6) y
     * aquí entra siempre como no superada; hará falta un puerto `transferTests()` sobre las
     * sesiones `TRANSFER_TEST` (docs/08 §4). Hasta entonces el veredicto lo dice (`transferMissing`)
     * y el nivel 8 no se abre.
     */
    private suspend fun levelStep(
        session: SessionRecord,
        sustainableWpm: Int?,
        at: Instant,
    ): LevelOutcome? {
        val levelId = session.levelId
        if (session.plannedBy != SessionOrigin.LEVEL_PROGRAM || levelId == null) return null
        val counted = sessions.ofLevel(levelId).filter { it.countsForLevel }
        val verdict = progression.evaluate(
            levelId = levelId,
            sessions = counted.toLevelSessions(),
            transferTestPassed = TRANSFER_TEST_PASSED,
        )
        val stored = levels.get(levelId)
            ?: error("el nivel $levelId no tiene fila: la base no se sembró (docs/03 §2.8)")
        val nextId = levelId + 1
        // el siguiente, si el criterio lo abre y existe: el 9 no tiene final
        val next = if (verdict.unlockNext) levels.get(nextId) else null
        // cuándo quedó abierto: [at] si lo abre esta llamada o el cierre que se está repitiendo
        val openedAt = next?.let { it.unlockedAt ?: at }
        val progress = stored.counting(counted, sustainableWpm)
            .let { if (openedAt != null && it.completedAt == null) it.copy(completedAt = at) else it }
        val unlock = next?.takeIf { it.unlockedAt == null }?.let { LevelUnlock(nextId, at, session.profileId) }
        if (progress != stored || unlock != null) levels.commitProgress(progress, unlock)
        return LevelOutcome(levelId, verdict, progress, nextId.takeIf { openedAt == at })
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
     * WPM sin su comprensión no es un resultado (CLAUDE.md, regla 2). El máximo lo toma la base
     * ([ProfileRepository.recordResult]); [profile] solo ahorra la escritura cuando no hay nada que
     * subir, y como estos máximos solo los escribe el cierre, que va bajo el cerrojo del barrido, lo
     * leído no puede estar por encima de lo guardado.
     */
    private suspend fun recordMaxima(
        profile: UserProfileRecord,
        session: SessionRecord,
    ) {
        val comprehension = session.comprehension ?: return
        val wpm = session.achievedWpm.roundToInt()
        val best = profile.bestComprehension
        if (wpm > profile.maxWpmEverRecorded || best == null || comprehension > best) {
            profiles.recordResult(profile.id, wpm, comprehension)
        }
    }
}
