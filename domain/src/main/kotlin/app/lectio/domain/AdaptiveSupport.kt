package app.lectio.domain

import app.lectio.core.model.AdaptiveBucket
import app.lectio.core.model.AdaptiveStateRecord
import app.lectio.core.model.AdaptiveUpdateRecord
import app.lectio.core.model.FatigueReportRecord
import app.lectio.core.model.GenreFamily
import app.lectio.core.model.ModeFamily
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionRole
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.UserProfileRecord
import app.lectio.engine.adaptive.AdaptiveConfig
import app.lectio.engine.adaptive.AdaptiveState
import app.lectio.engine.adaptive.Adjustment
import app.lectio.engine.adaptive.AdjustmentReason
import app.lectio.engine.adaptive.CurveParams
import app.lectio.engine.adaptive.Estimate
import app.lectio.engine.adaptive.FatigueAdvice
import app.lectio.engine.adaptive.FatigueCap
import app.lectio.engine.adaptive.FatigueSample
import app.lectio.engine.adaptive.LevelSession
import app.lectio.engine.adaptive.Lever
import app.lectio.engine.adaptive.Observation
import app.lectio.engine.adaptive.PlateauAdvice
import java.time.Instant

/*
 * Lo que comparten los casos de uso del adaptativo (docs/04 §6): cómo una sesión se vuelve bucket
 * y observación, cómo el estado y el ajuste del motor van y vuelven de los registros de
 * `:core:model`, y de dónde parte un bucket que todavía no tiene estado.
 */

/**
 * El bucket de una sesión (docs/10 §92b): su perfil, la familia de su modo y la de su género. `null`
 * si el modo no tiene familia —un ejercicio, una prueba sobre texto ya leído—: entonces no hay
 * adaptativo para esa sesión, aunque siga contando para el perfil.
 */
fun SessionRecord.adaptiveBucket(): AdaptiveBucket? =
    ModeFamily.of(mode)?.let { AdaptiveBucket(profileId, it, GenreFamily.of(textGenre)) }

/**
 * El WPM de una sesión en el eje de su familia (docs/03 §6, `AdaptiveUpdateRecord.observedWpm`):
 * el **nominal** donde el ritmo lo impone la app —palabra a palabra, grupos y página con
 * marcapasos—, porque es la palanca que el controlador mueve; y el **real** en la página libre,
 * donde nadie impone ritmo y el nominal es 0.
 */
fun SessionRecord.observedWpm(family: ModeFamily): Double = when (family) {
    ModeFamily.WORD_BY_WORD, ModeFamily.CHUNKED, ModeFamily.PACED_PAGE -> nominalWpm.toDouble()
    ModeFamily.FREE_PAGE -> achievedWpm
}

/** Si la sesión es una observación: cerrada, con comprensión medida y dentro del análisis. */
val SessionRecord.isMeasuredForAnalysis: Boolean
    get() = !isOpen && comprehension != null && !excludedFromAnalysis

/**
 * Si la sesión alimenta la curva de su bucket (docs/09 §12, G98): las libres y las del programa. La
 * línea base solo da el prior, que sale del perfil ([initialAdaptiveState]) y no de la curva; los
 * experimentos y la transferencia no dan nada, porque miden una condición que el adaptativo no
 * gobierna y contarlas movería en silencio las rachas, la curva y el objetivo del bucket.
 *
 * Estas sesiones pasan igual por el controlador, sin observación ([SessionObservations]): como
 * `NOT_MEASURED` solo mueven la fatiga, que es de la persona (G111), y el barrido no necesita
 * tratarlas aparte, ni dejarlas fuera y que `closedWithoutOutcome` las devuelva siempre.
 */
val SessionRecord.feedsCurve: Boolean
    get() = plannedBy == SessionOrigin.FREE || plannedBy == SessionOrigin.LEVEL_PROGRAM

/** Si la sesión fue un sondeo (docs/04 §6.5). Las filas anteriores a la v6 no lo fueron: el sondeo no existía. */
val SessionRecord.isProbe: Boolean
    get() = SessionRole.of(role) == SessionRole.PROBE

/**
 * Si la sesión cuenta para el nivel que la planificó (docs/07 §6, docs/10 §118b): del programa, con
 * su nivel, medida y dentro del análisis, y no un sondeo, que lee por encima del techo a propósito
 * y no mide el nivel. Es **el** filtro, escrito una vez: lo aplican `ApplySessionOutcome` al
 * cerrar cada sesión, `ObserveLevelStatus` para la pantalla de niveles y `PlanProgramSession`
 * para los géneros que ya cuentan; si uno de los tres contara sesiones distintas, el perfil y el
 * resumen dirían dos cosas del mismo nivel.
 */
val SessionRecord.countsForLevel: Boolean
    get() = plannedBy == SessionOrigin.LEVEL_PROGRAM && levelId != null && isMeasuredForAnalysis && !isProbe

/** Las sesiones que cuentan para un nivel, tal como las lee `LevelProgression`: en orden, la más reciente al final. */
fun List<SessionRecord>.toLevelSessions(): List<LevelSession> =
    filter { it.countsForLevel }.sortedBy { it.startedAt }.map { LevelSession(it.comprehension!!, it.textGenre) }

/**
 * La observación que una sesión de un solo bloque aporta a su bucket (docs/04 §6.2), o `null` si
 * no aporta ninguna. Hasta la capa F, que traerá varios bloques por sesión, una sesión es una
 * observación: el WPM en el eje de su familia, la comprensión corregida por azar de la sesión y,
 * como peso, las respuestas que puntuaron.
 */
class SessionObservations(private val questions: QuestionRepository) {
    /**
     * `null` cuando la sesión no es una observación ([isMeasuredForAnalysis]), cuando su origen no
     * alimenta la curva ([feedsCurve]: línea base, experimento, transferencia) y también, sin fingir
     * lo contrario, cuando no hay eje o no hay peso: un WPM que no es positivo —una página libre sin
     * tiempo activo— o ninguna respuesta que puntúe no describen cómo se leyó, y una observación
     * así el motor la rechaza. Es raro: con comprensión medida hay al menos cuatro ítems (docs/09
     * §10, G51).
     */
    suspend fun of(
        session: SessionRecord,
        family: ModeFamily,
    ): Observation? {
        val corrected = session.comprehensionCorrected
        if (!session.isMeasuredForAnalysis || !session.feedsCurve || corrected == null) return null
        val wpm = session.observedWpm(family)
        val weight = questions.scoringAnswerCount(session.id)
        return if (wpm > 0.0 && weight > 0) Observation(wpm, corrected, weight.toDouble(), session.isProbe) else null
    }
}

/** Las dos escalas que el motor lee de un informe de fatiga (docs/04 §6.4). */
fun FatigueReportRecord.toSample(): FatigueSample = FatigueSample(visualFatigue, mentalFatigue)

/**
 * Cuántos informes de fatiga recientes necesita el controlador: las tres últimas modulan (docs/04
 * §6.4) y seis dicen si la fatiga sube (§6.5).
 */
const val FATIGUE_HISTORY: Int = 2 * FatigueCap.RECENT_SESSIONS

/**
 * Hasta cuándo cuenta la fatiga que había al cerrar [session]: el instante de su informe ([own]), o
 * su cierre si no lo tuvo; `null` si sigue abierta. Lo que se rellenó después es de otra sesión
 * posterior, y el ajuste de esta no puede depender de ello.
 */
fun fatigueCutoff(
    session: SessionRecord,
    own: FatigueReportRecord?,
): Instant? = own?.recordedAt ?: session.endedAt

/**
 * La fatiga que había al cerrar [session] (docs/04 §6.4): de [reports], en cualquier orden, los
 * rellenados hasta [fatigueCutoff], y de ellos los últimos [FATIGUE_HISTORY], en orden cronológico.
 * Es **la** regla, escrita una vez: la aplican `ApplySessionOutcome` al cerrar (sobre lo que la
 * consulta ya acotó a ese corte) y `ReconstructAdaptiveState` al rehacer el historial (sobre todos).
 * Sin el corte en el cierre, una sesión aplicada tarde —el lector salió de su fatiga sin guardar y
 * la siguiente se cerró antes que el barrido— modulaba su objetivo con la fatiga de la de después,
 * y la reconstrucción, que sí cortaba, no lo repetía.
 */
fun recentFatigueAt(
    reports: List<FatigueReportRecord>,
    session: SessionRecord,
    own: FatigueReportRecord?,
): List<FatigueReportRecord> {
    val cutoff = fatigueCutoff(session, own) ?: return emptyList()
    return reports.filter { !it.recordedAt.isAfter(cutoff) }.sortedBy { it.recordedAt }.takeLast(FATIGUE_HISTORY)
}

/**
 * Las muestras de fatiga en la forma que el controlador exige: [recent] en orden cronológico y,
 * si la sesión que se cierra tiene informe ([own]), el suyo **el último** y una sola vez, esté o no
 * ya entre los recientes. El controlador comprueba que el último del historial sea el de la sesión.
 */
fun fatigueSamples(
    recent: List<FatigueReportRecord>,
    own: FatigueReportRecord?,
): List<FatigueSample> {
    val others = recent.filter { it.sessionId != own?.sessionId }.map { it.toSample() }
    return if (own == null) others else others.takeLast(FATIGUE_HISTORY - 1) + own.toSample()
}

/**
 * La configuración del controlador para un bucket de [family], con lo que el snapshot no congela:
 * `minWpm` se aplica en vivo sin cambiar de sesión (docs/07 §2.7, G22), así que el motor lo recibe
 * de los ajustes de hoy.
 *
 * Y la página libre —el modo 1 sin marcapasos— no admite sondeos (`AdaptiveConfig.probesAllowed`):
 * un sondeo es un ritmo impuesto, y ahí nadie lo impone; el lector la abre sin sugerencia y con el
 * papel corriente (G137). Con los sondeos encendidos, cada resumen con meseta anunciaba «la próxima
 * sesión será un sondeo» que no llegaba nunca, y la fila del ajuste lo guardaba. Lo leen el cierre
 * y la reconstrucción, con la misma familia, para que decidan lo mismo.
 */
fun adaptiveConfigOf(
    prefs: UserPreferences,
    family: ModeFamily,
): AdaptiveConfig = AdaptiveConfig(minTargetWpm = prefs.minWpm, probesAllowed = family != ModeFamily.FREE_PAGE)

/**
 * De dónde parte un bucket sin estado (docs/04 §6.2): de la línea base del perfil si la hay
 * (docs/10 §83b), que fija el prior y el objetivo de partida, y si no, del prior de la
 * configuración con el WPM por defecto de los ajustes como objetivo. [comprehensionTarget] es el
 * objetivo bruto de la sesión que abre el bucket.
 *
 * Una línea base por debajo del suelo del objetivo —un `minWpm` subido en Ajustes después de
 * medirla— se sube al suelo: el motor no admite un objetivo de partida por debajo de él.
 *
 * **La rama de la línea base no se ejecuta hoy fuera de los tests.** Ningún caso de uso escribe
 * `baselineWpm`, `baselineComprehension` ni `baselineMeasuredAt`: `ConventionalViewModel` abre
 * sesiones con `origin = BASELINE`, pero nada las cierra en el perfil, así que todo bucket parte del
 * prior de la configuración. Falta el caso de uso que guarde la línea base al cerrar su sesión, y
 * queda para cuando A5 la haga posible (docs/10 §83b, CLAUDE.md «Estado»). Lo mismo con
 * `UserProfileRecord.preferredWordsPerFixation`: nace con su centinela, nadie la lee ni la rellena
 * desde `UserSettings.wordsPerFixation`, y el consejo de palanca de docs/04 §6.5 sale del snapshot
 * (`PlateauAdvice.leverFor`), no de ella. Son promesas del modelo sin escritura que las sostenga.
 */
fun initialAdaptiveState(
    profile: UserProfileRecord,
    prefs: UserPreferences,
    comprehensionTarget: Double,
    config: AdaptiveConfig,
): AdaptiveState {
    val baseline = profile.baselineWpm
    return if (baseline != null && baseline > 0) {
        AdaptiveState.fromBaseline(baseline.coerceAtLeast(config.minTargetWpm), comprehensionTarget, config)
    } else {
        AdaptiveState.initial(prefs.defaultWpm.coerceAtLeast(config.minTargetWpm), comprehensionTarget, config)
    }
}

/**
 * El estado del motor desde su registro. La racha de fatiga no está en la fila del bucket: es de la
 * persona (`UserProfileRecord.fatigueStreak`) y quien llama la trae del perfil.
 */
fun AdaptiveStateRecord.toEngine(fatigueStreak: Int): AdaptiveState = AdaptiveState(
    prior = CurveParams(asymptote = priorAsymptote, w50 = priorW50, slope = priorSlope),
    w50 = w50,
    slope = slope,
    asymptote = asymptote,
    fitConfidence = fitConfidence,
    observationCount = observationCount,
    currentTargetWpm = currentTargetWpm,
    sustainableWpm = sustainableWpm,
    sustainableWpmError = sustainableWpmError,
    plateauDetected = plateauDetected,
    plateauWpm = plateauWpm,
    lastComprehension = lastComprehension,
    consecutiveHighComprehension = consecutiveHighComprehension,
    consecutiveLowComprehension = consecutiveLowComprehension,
    sessionsSinceProbe = sessionsSinceProbe,
    fatigueCap = fatigueCap,
    fatigueStreak = fatigueStreak,
)

/** El registro de un estado del motor, sin la racha de fatiga, que va al perfil. */
fun AdaptiveState.toRecord(
    bucket: AdaptiveBucket,
    updatedAt: Instant,
): AdaptiveStateRecord = AdaptiveStateRecord(
    bucket = bucket,
    priorAsymptote = prior.asymptote,
    priorW50 = prior.w50,
    priorSlope = prior.slope,
    w50 = w50,
    slope = slope,
    asymptote = asymptote,
    fitConfidence = fitConfidence,
    observationCount = observationCount,
    currentTargetWpm = currentTargetWpm,
    sustainableWpm = sustainableWpm,
    sustainableWpmError = sustainableWpmError,
    plateauDetected = plateauDetected,
    plateauWpm = plateauWpm,
    lastComprehension = lastComprehension,
    consecutiveHighComprehension = consecutiveHighComprehension,
    consecutiveLowComprehension = consecutiveLowComprehension,
    sessionsSinceProbe = sessionsSinceProbe,
    fatigueCap = fatigueCap,
    updatedAt = updatedAt,
)

/**
 * Los consejos de meseta (docs/04 §6.5) por su nombre, que es como los guarda
 * `AdaptiveUpdateRecord.plateauAdvice`. Tres son objetos y van por su nombre a secas; la palanca
 * lleva sus datos —cuál, desde dónde y hasta dónde— separados por dos puntos, que no es la coma
 * con la que la fila separa consejos. Ida y vuelta, para que el ajuste guardado se pueda volver a
 * enseñar tal como se decidió.
 */
object PlateauAdviceNames {
    const val PROBE = "PROBE"
    const val CHANGE_GENRE = "CHANGE_GENRE"
    const val REST = "REST"
    const val CHANGE_LEVER = "CHANGE_LEVER"
    private const val SEPARATOR = ':'

    fun encode(advice: PlateauAdvice): String = when (advice) {
        PlateauAdvice.Probe -> PROBE
        PlateauAdvice.ChangeGenre -> CHANGE_GENRE
        PlateauAdvice.Rest -> REST
        is PlateauAdvice.ChangeLever ->
            listOf(CHANGE_LEVER, advice.lever.name, advice.from, advice.to).joinToString(SEPARATOR.toString())
    }

    /** El consejo con ese nombre; falla si esta versión no lo conoce o la palanca está mal guardada. */
    fun decode(name: String): PlateauAdvice =
        requireNotNull(decodeOrNull(name)) { "consejo de meseta desconocido o mal guardado: $name" }

    /**
     * Como [decode], pero `null` con un nombre que esta versión no conoce o una palanca a la que le
     * falta un dato: es lo que se usa al releer una fila guardada, donde un nombre de otra fase
     * tiene que caber sin reventar (como `SessionRole.of`).
     */
    fun decodeOrNull(name: String): PlateauAdvice? {
        val parts = name.split(SEPARATOR)
        return when (parts.first()) {
            PROBE -> PlateauAdvice.Probe
            CHANGE_GENRE -> PlateauAdvice.ChangeGenre
            REST -> PlateauAdvice.Rest
            CHANGE_LEVER -> leverOrNull(parts)
            else -> null
        }
    }

    private fun leverOrNull(parts: List<String>): PlateauAdvice.ChangeLever? {
        if (parts.size != LEVER_PARTS) return null
        val lever = Lever.entries.firstOrNull { it.name == parts[1] }
        val from = parts[2].toIntOrNull()
        val to = parts[LEVER_TO].toIntOrNull()
        return if (lever != null && from != null && to != null) PlateauAdvice.ChangeLever(lever, from, to) else null
    }

    private const val LEVER_PARTS = 4
    private const val LEVER_TO = 3
}

/**
 * El ajuste tal como se decidió, desde su registro: es lo que `ApplySessionOutcome` devuelve cuando
 * la sesión ya se cerró una vez. La velocidad sostenible va con su error si se guardó; el consejo de
 * fatiga es uno o ninguno; los de meseta vuelven por [PlateauAdviceNames].
 *
 * Los nombres se guardan como texto justo para que quepa uno que esta versión no conozca —una fase
 * que renombre un motivo deja las filas antiguas con el viejo—, y aquí se leen como `SessionRole.of`
 * lee `session.role`: sin lanzar. Un motivo desconocido se enseña como [AdjustmentReason.UNKNOWN]
 * con su `targetBefore → targetAfter`, que sí se entiende; un consejo desconocido se omite. Es el
 * camino de volver a abrir un resumen, y no puede reventar por una fila antigua.
 */
fun AdaptiveUpdateRecord.toAdjustment(): Adjustment = Adjustment(
    reason = AdjustmentReason.entries.firstOrNull { it.name == reason } ?: AdjustmentReason.UNKNOWN,
    targetBefore = targetBefore,
    targetAfter = targetAfter,
    sustainable = sustainableWpm?.let { Estimate(it, sustainableWpmError ?: 0) },
    probeNext = probeNext,
    probeWpm = probeWpm,
    fatigueAdvice = fatigueAdvice.firstNotNullOfOrNull { name -> FatigueAdvice.entries.firstOrNull { it.name == name } }
        ?: FatigueAdvice.NONE,
    plateauAdvice = plateauAdvice.mapNotNull(PlateauAdviceNames::decodeOrNull),
    curveActive = curveActive,
)
