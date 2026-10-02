package app.lectio.domain

import app.lectio.core.model.AdaptiveBucket
import app.lectio.core.model.AdaptiveUpdateRecord
import app.lectio.core.model.FatigueReportRecord
import app.lectio.core.model.LevelProgressRecord
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.UserProfileRecord
import app.lectio.engine.adaptive.AdaptiveConfig
import app.lectio.engine.adaptive.AdaptiveController
import app.lectio.engine.adaptive.AdaptiveOutcome
import app.lectio.engine.adaptive.Adjustment
import app.lectio.engine.adaptive.BucketHistory
import app.lectio.engine.adaptive.FatigueAdvice
import app.lectio.engine.adaptive.LevelProgression
import app.lectio.engine.adaptive.LevelSession
import app.lectio.engine.adaptive.LevelTable
import app.lectio.engine.adaptive.LevelVerdict
import app.lectio.engine.adaptive.Observation
import app.lectio.engine.adaptive.SessionReport
import java.time.Clock
import java.time.Instant
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.first

/**
 * Lo que cerrar una sesión deja para el resumen (docs/07 §7.4): el ajuste explicado de cada bucket
 * que tocó, el estado del nivel si la sesión era del programa y el perfil al día.
 *
 * @property adjustments uno por bucket que la sesión tocó ([adaptiveBucketsOf]), en el orden de su
 *   primer paso que observa: una sesión de un texto toca uno como mucho; una con plan, varios —el par
 *   palabra a palabra, la lectura del nivel en el modo 5—. Vacía si ningún paso tiene bucket —su modo
 *   no tiene familia (docs/10 §92b)— y por tanto ningún adaptativo la leyó. La sesión sigue contando
 *   para el perfil.
 * @property level `null` si la sesión no la planificó el programa de niveles.
 */
data class SessionOutcome(
    val adjustments: List<BucketAdjustment>,
    val level: LevelOutcome?,
    val profile: UserProfileRecord,
)

/** El ajuste que una sesión dejó en uno de sus buckets. */
data class BucketAdjustment(
    val bucket: AdaptiveBucket,
    val adjustment: Adjustment,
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
 * que dejó cada bucket que tocó por su controlador, guarda los estados nuevos y los ajustes como
 * registro, y mantiene el nivel y el perfil. Desde la v7 lo lee **de los pasos** (docs/04
 * §6.6, [SessionObservations]): una sesión con plan lee varios textos en varios modos, y cada paso de
 * lectura con preguntas inmediatas es una observación de **su** bucket. En una sesión de un texto el
 * paso 0 es la sesión, y todo sale como cuando esto leía la fila `session`.
 *
 * **Una actualización por sesión y bucket** (G113): todas las observaciones de un bucket en la sesión
 * entran en un solo `update`, que cuenta una sesión para las rachas, el sondeo y la fatiga; el par de
 * los bloques 4 y 5 de docs/07 §7.1 es además una sola observación. **La racha de fatiga avanza una vez
 * por sesión**: cada bucket parte de la del perfil, así que todos dejan la misma, y se escribe una vez.
 *
 * Es **idempotente**: si la sesión ya dejó sus ajustes (`adaptive_update` lo garantiza con su índice
 * único), devuelve los guardados sin recalcular nada, y la pantalla puede volver a pedirlo tras una
 * muerte del proceso. Los ajustes y los estados de **todos** sus buckets, con la racha de fatiga del
 * perfil, se escriben **en una sola transacción** ([AdaptiveRepository.commitSession]): el barrido da
 * por aplicada una sesión en cuanto tiene una fila en `adaptive_update`, así que por separado una
 * muerte tras el primer bucket dejaba los demás sin aplicar para siempre; y dentro de cada bucket, el
 * estado avanzado sin ajuste hacía que el siguiente cierre aplicara la misma sesión dos veces sobre él.
 *
 * **Esa transacción es la marca de «aplicada», y va la última**: primero se escribe la línea base, si la
 * sesión es una y se midió, después se decide todo —sin escribir nada más—, se suben los máximos del
 * perfil y se cuenta la sesión en su nivel, y solo al final se escriben los ajustes. Si el proceso muere
 * o algo falla antes, la sesión sigue sin fila en `adaptive_update` y el barrido la vuelve a pasar
 * entera, que es el único camino de una sesión con plan abandonada (docs/02 §4); con la
 * marca primero, lo que quedaba detrás no lo repetía nadie más que el resumen, y el nivel y el perfil
 * dejaban de coincidir con el adaptativo para siempre. Lo que
 * va antes se puede repetir sin daño: los máximos los toma la base con `MAX` y no bajan; el nivel
 * vuelve a contar desde los pasos, con el cierre de la sesión como instante ([levelStep]), y su fila, la
 * del siguiente si esta sesión lo abre y el nivel vigente van en una sola transacción
 * ([LevelRepository.commitProgress]), así que una muerte a mitad no deja el siguiente abierto con el
 * vigente sin subir.
 *
 * **El perfil se escribe por columnas** ([ProfileRepository]): la racha, los máximos y el nivel
 * vigente, cada uno solo lo suyo. El cierre de otra sesión (`SessionLifecycle.finish`) y el cambio de
 * nivel a mano ([ChangeCurrentLevel]) corren fuera del cerrojo del barrido, que en la primera pasada
 * de la v6 aplica meses de sesiones; con el perfil leído al empezar y reescrito entero al acabar,
 * lo que escribieran entretanto se perdía. [SessionOutcome.profile] es el que queda en la base.
 *
 * **La línea base** también ([RecordBaseline]), y por aquí porque es donde pasa una sola vez cada sesión
 * cerrada y con barrido para las que se quedaron sin aplicar: si esta sesión es una línea base con sus
 * dos lecturas medidas, sus tres columnas del perfil, y si no, nada (docs/10 §83b). Se repite sin daño:
 * la base solo escribe la primera. **Va antes que la decisión del adaptativo, y el perfil se relee**: los
 * buckets de sus dos lecturas nacen en este mismo cierre y su prior sale del perfil (docs/04 §6.2, G102),
 * así que con el perfil de antes la línea base recién medida no habría sido el prior de nada.
 *
 * **La fatiga de la sesión tiene que estar guardada antes de invocarlo** (`FatigueRepository.save`):
 * en docs/07 §7.1 el bloque 10 es la fatiga y el 11 el resumen con el ajuste, y ese orden no es
 * decorativo. El informe entra congelado en los ajustes —la racha, el tope y el consejo salen de él—,
 * y la decisión no se rehace después: el índice único de `adaptive_update` hace que una segunda
 * llamada devuelva lo guardado. Invocarlo antes de guardar la fatiga deja unos ajustes sin la fatiga
 * de su sesión para siempre.
 *
 * Lo que entra al controlador de cada bucket, y de dónde sale:
 * - **El estado del bucket**, o uno de partida ([initialAdaptiveState]) si no lo hay; en los dos
 *   casos con la racha de fatiga del perfil, que es de la persona y no del bucket.
 * - **La configuración** con el `minWpm` de los ajustes de hoy, que el snapshot no congela, y sin
 *   sondeos en la página libre ([adaptiveConfigOf]).
 * - **Las observaciones** de los pasos de la sesión en el bucket ([SessionObservations]), o ninguna si
 *   ninguno se midió, quedó fuera del análisis o el origen de la sesión no alimenta la curva
 *   ([feedsCurve]: línea base, experimento, transferencia): entonces el motivo es `NOT_MEASURED`,
 *   pero la sesión pasa igual por el controlador, porque su fatiga cuenta. La configuración congelada
 *   y la comprensión bruta son las del bucket ([BucketObservations]).
 * - **El historial** ([history]): las últimas *K* observaciones **que el controlador vio** —las de las
 *   sesiones con ajuste observado en el bucket, sacadas otra vez de sus pasos— con las de esta sesión
 *   al final; la serie de velocidades sostenibles, en orden; y los informes de fatiga recientes con el
 *   de esta sesión al final si existe.
 */
// LongParameterList: los seis puertos que el cierre toca, cada uno con su nombre, más reloj e ids.
// TooManyFunctions: cada paso del cierre —adaptativo, historial, registro, nivel, máximos— con su nombre.
@Suppress("LongParameterList", "TooManyFunctions")
class ApplySessionOutcome(
    private val sessions: SessionRepository,
    questions: QuestionRepository,
    private val adaptive: AdaptiveRepository,
    private val fatigue: FatigueRepository,
    private val levels: LevelRepository,
    private val profiles: ProfileRepository,
    private val settings: SettingsRepository,
    private val clock: Clock,
    private val ids: IdSource,
    private val levelTable: LevelTable = LevelTable(),
    /**
     * Las pruebas de transferencia, para el criterio del nivel 7 ([levelSevenTransferPassed]); null
     * mientras nadie implemente el puerto, y entonces entra como no superada, igual que en la pantalla
     * ([ObserveLevelStatus]). Va al final y con valor por defecto para no romper a quien ya construye esto.
     */
    transfers: TransferRepository? = null,
) {
    private val observations = SessionObservations(questions)
    private val progression = LevelProgression(levelTable)

    /** Quien decide si el nivel 7 tiene su prueba superada; la regla es de `TransferTests`. */
    private val transferTests = transfers?.let { TransferTestPassed(sessions, it) }

    /** La línea base en el perfil, si esta sesión es una y se midió (docs/10 §83b, G102). */
    private val baseline = RecordBaseline(profiles)

    /** Falla si la sesión no existe o sigue abierta: el adaptativo lee sesiones cerradas. */
    suspend operator fun invoke(sessionId: String): SessionOutcome {
        val session = requireNotNull(sessions.get(sessionId)) { "no hay sesión $sessionId" }
        check(!session.isOpen) { "la sesión $sessionId sigue abierta: el adaptativo lee sesiones cerradas" }
        val profile = profiles.get(session.profileId)
            ?: error("el perfil ${session.profileId} no tiene fila: la base no se sembró (docs/03 §2.8)")
        val prefs = settings.preferences.first()
        val closedAt = checkNotNull(session.endedAt) { "la sesión $sessionId sigue abierta" }

        val steps = sessions.stepsFor(session)
        val observed = observations.of(session, steps)
        // La línea base, antes que el adaptativo y con el perfil releído: los buckets que esta misma
        // sesión toca —las dos lecturas del modo 1— nacen sin estado, y su prior sale del perfil
        // (`initialAdaptiveState`, docs/04 §6.2 y G102). Con el perfil de antes partían del WPM por
        // defecto de los ajustes y la línea base recién medida no era prior de nada, para siempre.
        val current = if (baseline(profile, session, steps)) {
            profiles.get(session.profileId)
                ?: error("el perfil ${session.profileId} no tiene fila: la base no se sembró (docs/03 §2.8)")
        } else {
            profile
        }
        val step = adaptiveStep(session, observed, current, prefs, clock.instant())
        recordMaxima(current, session, steps)
        val level = levelStep(session, levelSustainable(session, steps, observed, step), closedAt)
        // la marca de «aplicada», la última: lo de antes se repite entero si no llega a escribirse
        step.commit?.let { adaptive.commitSession(it) }
        val updated = profiles.get(session.profileId)
            ?: error("el perfil ${session.profileId} no tiene fila: la base no se sembró (docs/03 §2.8)")
        return SessionOutcome(step.adjustments, level, updated)
    }

    /**
     * Lo que dejaron los controladores: un ajuste por bucket y cuáles entraron en la curva con alguna
     * observación ([observed]), y lo que queda por escribir ([commit]): `null` si ya estaba guardado
     * —el camino idempotente— o si la sesión no toca ningún bucket.
     */
    private class AdaptiveStep(
        val adjustments: List<BucketAdjustment>,
        val observed: Set<AdaptiveBucket>,
        val commit: AdaptiveCommit?,
    )

    private suspend fun adaptiveStep(
        session: SessionRecord,
        buckets: List<BucketObservations>,
        profile: UserProfileRecord,
        prefs: UserPreferences,
        now: Instant,
    ): AdaptiveStep {
        if (buckets.isEmpty()) return AdaptiveStep(emptyList(), emptySet(), commit = null)
        // todos juntos o ninguno (commitSession): con uno guardado, la sesión ya se aplicó
        val stored = buckets.mapNotNull { adaptive.updateOf(session.id, it.bucket) }
        return if (stored.isNotEmpty()) storedStep(stored) else decideAll(session, buckets, profile, prefs, now)
    }

    /** Lo guardado la primera vez, sin recalcular nada: el camino idempotente. */
    private fun storedStep(stored: List<AdaptiveUpdateRecord>): AdaptiveStep = AdaptiveStep(
        adjustments = stored.map { BucketAdjustment(it.bucket, it.toAdjustment()) },
        observed = stored.filter { it.observedWpm != null }.map { it.bucket }.toSet(),
        commit = null,
    )

    /**
     * Cada bucket por su controlador, y todo lo que dejan en una sola escritura, que no se hace aquí:
     * es la marca de «aplicada» y va la última ([invoke]).
     */
    private suspend fun decideAll(
        session: SessionRecord,
        buckets: List<BucketObservations>,
        profile: UserProfileRecord,
        prefs: UserPreferences,
        now: Instant,
    ): AdaptiveStep {
        val own = fatigue.get(session.id)
        // cerrada, así que tiene corte: su informe o su cierre
        val cutoff = checkNotNull(fatigueCutoff(session, own)) { "la sesión ${session.id} sigue abierta" }
        val recent = recentFatigueAt(fatigue.latest(FATIGUE_HISTORY, upTo = cutoff), session, own)
        val decided = buckets.map { decide(it, profile, prefs, own, recent) }
        // cada bucket parte de la racha del perfil con la misma muestra: la que dejan es una, la de la sesión
        val streak = decided.first().outcome.state.fatigueStreak
        return AdaptiveStep(
            adjustments = decided.map { BucketAdjustment(it.observed.bucket, it.outcome.adjustment) },
            observed = decided.filter { it.observed.observations.isNotEmpty() }.map { it.observed.bucket }.toSet(),
            commit = AdaptiveCommit(
                profileId = session.profileId,
                fatigueStreak = streak,
                buckets = decided.map { (observed, outcome) ->
                    BucketCommit(
                        outcome.state.toRecord(observed.bucket, now),
                        updateRecord(session, observed, outcome, now),
                    )
                },
            ),
        )
    }

    /** Lo que el controlador decidió en un bucket, con lo que la sesión aportó a él. */
    private data class Decision(
        val observed: BucketObservations,
        val outcome: AdaptiveOutcome,
    )

    private suspend fun decide(
        observed: BucketObservations,
        profile: UserProfileRecord,
        prefs: UserPreferences,
        own: FatigueReportRecord?,
        recent: List<FatigueReportRecord>,
    ): Decision {
        val bucket = observed.bucket
        val config = adaptiveConfigOf(prefs, bucket.modeFamily)
        val state = (
            adaptive.get(bucket)?.toEngine(profile.fatigueStreak)
                ?: initialAdaptiveState(profile, prefs, observed.snapshot.comprehensionTarget, config)
            ).copy(fatigueStreak = profile.fatigueStreak)
        val report = SessionReport(
            snapshot = observed.snapshot,
            observations = observed.observations,
            comprehensionRaw = observed.comprehensionRaw,
            fatigue = own?.toSample(),
        )
        val history = history(bucket, config, observed.observations, recent, own)
        return Decision(observed, AdaptiveController(config).update(state, report, history))
    }

    /**
     * Lo que el bucket recuerda, en la forma que el controlador exige: las observaciones nuevas al
     * final, en orden y una sola vez, la serie de sostenibles en orden y el informe de fatiga de la
     * sesión el último.
     *
     * El historial del bucket es **lo que el controlador vio**: las sesiones que dejaron ajuste con
     * observación en él (`observedUpdatesOf`), en el orden en que lo dejaron, con las observaciones que
     * sus pasos dieron **en este bucket** ([SessionObservations.of]). No todas las medidas del bucket:
     * las cerradas antes de que existiera el adaptativo —las de la fase 3 en una base anterior a la v6—
     * no pasaron por él, y contarlas aquí y no en `observationCount` hacía que el primer cierre dijera
     * «curva» con una observación y el siguiente sin medir dijera «reglas». `ReconstructAdaptiveState`
     * repite ese mismo conjunto, sacado igual de los pasos; si esto cambia, aquello también. Las filas
     * se piden por sesiones y la ventana es de observaciones: como cada sesión vista dejó al menos una,
     * [AdaptiveConfig.window] sesiones bastan para llenarla.
     *
     * La ventana de la meseta cuenta **sesiones con velocidad sostenible**, no filas: la regresión de
     * docs/04 §6.5 va sobre la sostenible de las últimas ocho, y una sesión sin medir, con la curva
     * aún por activar o con el objetivo inalcanzable no tiene sostenible ni ocupa sitio en ellas
     * (`sustainableUpdatesOf`). La de esta sesión la añade el controlador.
     *
     * La fatiga ([recent]) es la que había al cerrar la sesión ([recentFatigueAt]), no la de hoy:
     * aplicada tarde, los informes de las sesiones posteriores ya están guardados y no cuentan para ella.
     */
    private suspend fun history(
        bucket: AdaptiveBucket,
        config: AdaptiveConfig,
        current: List<Observation>,
        recent: List<FatigueReportRecord>,
        own: FatigueReportRecord?,
    ): BucketHistory {
        // la sesión que se cierra no está entre las vistas: si hubiera dejado ajuste, no se habría recalculado
        val seen = adaptive.observedUpdatesOf(bucket, config.window).asReversed()
        val previous = seen.flatMap { update ->
            val seenSession = sessions.get(update.sessionId) ?: return@flatMap emptyList()
            observations.of(seenSession, sessions.stepsFor(seenSession), bucket).observations
        }
        val sustainables = adaptive.sustainableUpdatesOf(bucket, config.plateauWindow).asReversed()
            .mapNotNull { it.sustainableWpm }
        return BucketHistory(
            observations = (previous + current).takeLast(config.window),
            sustainableWpms = sustainables,
            fatigue = fatigueSamples(recent, own),
        )
    }

    /**
     * El registro del ajuste de un bucket. Con una observación —la de una sesión de un texto, o la del
     * par— guarda la suya; con varias a WPM distintos, lo que resume el bucket ([BucketObservations]):
     * el historial de la curva no sale de aquí sino de los pasos.
     */
    private fun updateRecord(
        session: SessionRecord,
        observed: BucketObservations,
        outcome: AdaptiveOutcome,
        now: Instant,
    ): AdaptiveUpdateRecord {
        val adjustment = outcome.adjustment
        val state = outcome.state
        return AdaptiveUpdateRecord(
            id = ids.newId(),
            sessionId = session.id,
            bucket = observed.bucket,
            observedWpm = observed.observedWpm,
            observedComprehensionRaw = observed.comprehensionRaw,
            observedComprehensionCorrected = observed.comprehensionCorrected,
            observationWeight = observed.weight,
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
     * La velocidad sostenible que esta sesión deja en su nivel: la del bucket de su paso `forLevel`,
     * solo si ese paso cuenta para el nivel ([countsForLevelIn]) y entró en la curva con una observación.
     * La que arrastra un ajuste sin medir, la de un sondeo o la de otro bucket de la sesión no es «lo
     * mejor que se hizo en el nivel».
     */
    private fun levelSustainable(
        session: SessionRecord,
        steps: List<SessionStepRecord>,
        buckets: List<BucketObservations>,
        decided: AdaptiveStep,
    ): Int? = steps.filter { it.countsForLevelIn(session) }.firstNotNullOfOrNull { step ->
        buckets.firstOrNull { step.stepIndex in it.observedSteps }
            ?.bucket
            ?.takeIf { it in decided.observed }
            ?.let { bucket -> decided.adjustments.firstOrNull { it.bucket == bucket } }
            ?.adjustment?.sustainable?.wpm
    }

    /**
     * El nivel, solo si la sesión la planificó el programa (docs/07 §6): cuentan los pasos `forLevel` de
     * sus sesiones, medidos y dentro del análisis, sin los sondeos —un sondeo lee por encima del techo
     * a propósito y no mide el nivel— ([countsForLevelIn]), y el criterio decide. Desbloquear abre el
     * siguiente, cierra este y sube el nivel vigente del perfil si era este; **nunca baja solo** (docs/10
     * §91b).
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
     * [at] es **el cierre de la sesión** (`endedAt`), no el momento de aplicarla: el nivel se escribe
     * antes de la marca de «aplicada» y, si esta no llega, el barrido lo repite; con el mismo instante,
     * la repetición deja el mismo `unlockedAt` y el mismo `completedAt` y reconoce que el siguiente lo
     * abrió esta sesión ([LevelOutcome.unlockedLevelId]). Es además cuándo se cumplió el criterio, también
     * para una sesión que el barrido aplica días después.
     *
     * Las sesiones con nivel las abre «Entrenar»: los pasos que cuentan son los de [countsForLevelIn], el
     * mismo filtro que lee la pantalla de niveles (`ObserveLevelStatus`), para que el resumen y el perfil
     * digan lo mismo del mismo nivel. [sustainableWpm] es la de [levelSustainable].
     *
     * **El nivel 7 pide además una prueba de transferencia superada** (docs/07 §6), y se pregunta con la
     * misma regla que la pantalla ([levelSevenTransferPassed]): una prueba número 2, medida y dentro del
     * análisis, con comprensión bruta ≥ 0,80. Mientras nadie implemente `TransferRepository` no hay
     * ninguna fila que mirar, entra como no superada y el veredicto lo dice (`transferMissing`), así que
     * el nivel 8 no se abre. Se pregunta **solo cuando el nivel la pide**: leer las pruebas y los pasos de
     * sus sesiones en cada cierre de cualquier nivel serían dos consultas por nada.
     *
     * **Proponer bajar mira las sesiones del programa seguidas, no solo las del nivel** (docs/10 §91 ✅,
     * [demotionStreak]): las del propio nivel dan el acumulado para subir, y la racha la corta una sesión
     * del programa en otro nivel. Los demás niveles se leen solo cuando las últimas del propio ya
     * propondrían bajar.
     */
    private suspend fun levelStep(
        session: SessionRecord,
        sustainableWpm: Int?,
        at: Instant,
    ): LevelOutcome? {
        val levelId = session.levelId
        if (session.plannedBy != SessionOrigin.LEVEL_PROGRAM || levelId == null) return null
        val counted = sessions.levelStepsOf(levelId).filter { it.counts }
        // solo el 7 la pide: con `&&` delante, los demás niveles no leen las pruebas ni sus pasos
        val needsTransfer = levelTable[levelId].criterion?.requiresTransferTest == true
        val own = counted.toLevelSessions()
        val verdict = progression.evaluate(
            levelId = levelId,
            sessions = own,
            transferTestPassed = needsTransfer && levelSevenTransferPassed(transferTests),
            streak = demotionStreak(levelId, counted, own),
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

    /**
     * La racha para proponer bajar de [levelId] (docs/10 §91 ✅: «tres sesiones del programa **seguidas**»,
     * [demotionStreakOf]): una sesión del programa en otro nivel la corta.
     *
     * Para no leer los nueve niveles en cada cierre, solo se miran cuando hace falta: si las últimas
     * `demotion.streak` del propio nivel ([own]) no están todas por debajo del umbral, la propuesta ya es
     * falsa con ellas y se devuelven tal cual. Si lo están, se cargan los pasos de todos los niveles y se
     * corta la cola por la primera sesión que cuente de otro. La cola seguida es siempre un final de [own],
     * así que con ella el veredicto solo puede pasar de verdadero a falso, nunca al revés.
     */
    private suspend fun demotionStreak(
        levelId: Int,
        counted: List<LevelStep>,
        own: List<LevelSession>,
    ): List<LevelSession> {
        val rule = levelTable.demotion
        val tail = own.takeLast(rule.streak)
        val couldPropose = tail.size >= rule.streak && tail.all { it.comprehensionRaw < rule.thresholdRaw }
        if (!couldPropose) return own
        val others = levelTable.levels.filter { it.id != levelId }.flatMap { sessions.levelStepsOf(it.id) }
        return (counted + others).demotionStreakOf(levelId).toLevelSessions()
    }

    /** La fila del nivel con los pasos que cuentan —uno por sesión— y sus mejores marcas, que no bajan. */
    private fun LevelProgressRecord.counting(
        counted: List<LevelStep>,
        sustainableWpm: Int?,
    ): LevelProgressRecord = copy(
        sessionsCompleted = counted.size,
        bestComprehension = listOfNotNull(bestComprehension, counted.maxOfOrNull { it.step.comprehension!! })
            .maxOrNull(),
        bestSustainableWpm = listOfNotNull(bestSustainableWpm, sustainableWpm).maxOrNull(),
    )

    /**
     * Los máximos del perfil (docs/03 §2.8), con los pasos medidos y dentro del análisis
     * ([isMeasuredIn]): un WPM sin su comprensión no es un resultado (CLAUDE.md, regla 2), así que solo
     * los de un paso con su comprensión medida. Los dos máximos son columnas independientes —el mayor WPM
     * real y la mejor comprensión— y cada uno sube con lo mejor de la sesión: el WPM, con el del paso
     * más rápido; la comprensión, con la de la mejor **lectura**, el par junto
     * ([SessionObservations.readingComprehensions]): el mejor de sus dos pasos de tres ítems por separado
     * sería un porcentaje que finge una resolución que no hay (docs/06 §7). El máximo
     * lo toma la base ([ProfileRepository.recordResult]); [profile] solo ahorra la escritura cuando no
     * hay nada que subir, y como estos máximos solo los escribe el cierre, que va bajo el cerrojo del
     * barrido, lo leído no puede estar por encima de lo guardado. En una sesión de un texto, el paso 0
     * es la sesión.
     */
    private suspend fun recordMaxima(
        profile: UserProfileRecord,
        session: SessionRecord,
        steps: List<SessionStepRecord>,
    ) {
        val measured = steps.filter { it.isMeasuredIn(session) }
        val comprehension = observations.readingComprehensions(session, steps).maxOrNull() ?: return
        val wpm = measured.maxOf { it.achievedWpm.roundToInt() }
        val best = profile.bestComprehension
        if (wpm > profile.maxWpmEverRecorded || best == null || comprehension > best) {
            profiles.recordResult(profile.id, wpm, comprehension)
        }
    }
}
