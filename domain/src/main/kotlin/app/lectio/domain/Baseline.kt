package app.lectio.domain

import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.TextGenre
import app.lectio.core.model.UserProfileRecord
import app.lectio.core.model.coherent
import app.lectio.core.model.corpus.CorpusReservation
import app.lectio.engine.adaptive.LevelTable
import app.lectio.engine.tokenizer.LanguageProfile
import java.time.Clock
import java.time.Duration
import java.time.Instant
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.first

/*
 * La línea base (docs/10 §83b, §84d y §85b; docs/07 §6.2): la medida inicial, dos textos
 * convencionales de géneros distintos con diez preguntas cada uno más los dos ejercicios, en dos rondas
 * separadas por una semana. Es una sesión con plan como las demás —la escribe [StartTrainingSession] y la
 * lleva su anfitrión—, y lo propio de ella es qué lee, para qué pregunta y qué deja en el perfil.
 */

/** Los dos textos de una ronda, de géneros distintos (docs/10 §84b). */
const val BASELINE_TEXTS = 2

/**
 * Diez ítems por texto (docs/10 §84b). Es lo que se **pide**: una medida comparable son 10–12 ítems, es
 * decir las dos variantes del mismo texto a la vez, sin reparto (docs/06 §2.4 y §7), así que el paso
 * enseña las que den las variantes que queden sin usar y guarda esa cuenta al prepararlas.
 */
const val BASELINE_QUESTIONS = 10

/** Dos rondas (docs/10 §85b): la primera es la referencia, la segunda estima el efecto de práctica. */
const val BASELINE_ROUNDS = 2

/** «Dos líneas base separadas por una semana» (docs/10 §85b). La segunda se propone, no se impone. */
val BASELINE_ROUND_GAP: Duration = Duration.ofDays(7)

/**
 * Una ronda de la línea base **medida**: sus dos lecturas terminadas, dentro del análisis y con su
 * comprensión ([SessionStepRecord.isMeasuredIn], el mismo filtro que usan los niveles y los máximos del
 * perfil). Una pasada sin comprensión medida no es una línea base y no aparece aquí: la lectura y su
 * tiempo se guardan igual, en sus pasos, pero un WPM sin su comprensión no es un resultado
 * (docs/00 P1, CLAUDE.md regla 2).
 *
 * @property wpm la media de los WPM reales de las dos lecturas 🟦: la línea base es un solo número
 *   —el prior de la curva parte de él (docs/04 §6.2, G102)— y los dos textos pesan lo mismo, que es lo
 *   que los hace comparables entre rondas. Ningún documento fija la agregación.
 * @property comprehension la media de sus comprensiones **brutas**, que es la escala de los umbrales
 *   (docs/10 §175a).
 */
data class MeasuredBaseline(
    val sessionId: String,
    val measuredAt: Instant,
    val wpm: Int,
    val comprehension: Double,
)

/**
 * La línea base de [session] si es una sesión de línea base medida; null si no lo es, si sigue abierta o
 * si alguna de sus dos lecturas no se midió. Lo leen el perfil ([RecordBaseline]) y la cuenta de rondas
 * ([BaselineRounds]), que así deciden lo mismo.
 */
fun measuredBaselineOf(
    session: SessionRecord,
    steps: List<SessionStepRecord>,
): MeasuredBaseline? {
    val endedAt = session.endedAt
    val readings = steps.filter { it.textId != null }.sortedBy { it.stepIndex }
    val measured = session.planKind == SessionPlanKind.BASELINE &&
        session.plannedBy == SessionOrigin.BASELINE &&
        endedAt != null &&
        readings.size == BASELINE_TEXTS &&
        readings.all { it.isMeasuredIn(session) }
    return if (!measured) {
        null
    } else {
        MeasuredBaseline(
            sessionId = session.id,
            measuredAt = checkNotNull(endedAt),
            wpm = readings.map { it.achievedWpm }.average().roundToInt(),
            comprehension = readings.map { checkNotNull(it.comprehension) }.average(),
        )
    }
}

/**
 * Lo que le falta a la línea base para poder hacerse: [texts] textos del corpus reservados para ella
 * (`reservedFor = BASELINE`, docs/06 §2.2), de géneros distintos y sin leer, y solo hay [available].
 *
 * [available] cuenta los que **sirven** y no los que quedan: un texto por género, porque la ronda pide
 * géneros distintos (docs/10 §84b) y dos del mismo valen por uno. Así la cifra de la tarjeta no dice
 * «hay 2 de los 2 que necesita» con el botón apagado.
 *
 * Con el corpus del MVP son cuatro, dos por ronda (docs/06 §2.4). Se quedan sin ellos si se leyeron ya
 * —leer un texto lo contamina para siempre como medida inicial— o si no están en la biblioteca, que es lo
 * que pasa si el corpus no se ha cargado.
 */
data class BaselineRequirement(
    val round: Int,
    val texts: Int,
    val available: Int,
)

/**
 * En qué punto está la línea base (docs/07 §6), para la tarjeta del perfil y para empezarla.
 *
 * @property round la ronda que toca, 1 o 2; null si las dos están medidas.
 * @property measured las rondas ya medidas, de la más antigua a la más reciente.
 * @property availableAt cuándo se podrá hacer [round]; null si ya se puede. La segunda espera siete días
 *   desde la primera (docs/10 §85b) y se propone, no se impone.
 * @property plan el plan de [round] si hay textos para ella, o lo que falta.
 * @property measurable los dos textos de [round] tienen todavía alguna variante curada de calidad A sin
 *   usar, que es lo único que la regla de oro admite en una medida (docs/06 §1). Con el corpus sin firmar
 *   (A5) es **false**: se puede leer y cronometrar, pero la comprensión saldrá «sin medir» y la pasada no
 *   servirá como línea base.
 * @property contaminated se entrenó entre la primera ronda y la segunda —o entre la primera y ahora
 *   mientras la segunda no esté medida—, así que la segunda ya no estima solo el efecto de práctica
 *   (docs/10 §85b). Con las dos rondas hechas se sigue diciendo: es entonces cuando hay una diferencia
 *   que leer. No se guarda en ninguna columna: es un hecho de las sesiones que hay entre las dos, y se
 *   deduce de ellas cada vez ([BaselineRounds.contaminatedBetween]).
 */
data class BaselineProgress(
    val round: Int?,
    val measured: List<MeasuredBaseline>,
    val availableAt: Instant?,
    val plan: TrainingPlan?,
    val measurable: Boolean,
    val contaminated: Boolean,
    /**
     * Cuántos textos reservados para la línea base quedan **sin leer**, los que una ronda puede usar.
     * Con el corpus del MVP son cuatro al empezar y dos tras la primera ronda. Se dice antes de empezar
     * porque leer uno lo gasta y no hay forma de deshacerlo ([PlanBaselineSession.available]).
     */
    val reservedUnread: Int = 0,
) {
    /** Cuántos gasta una pasada: los que lee (docs/10 §84b). */
    val spendsTexts: Int get() = BASELINE_TEXTS

    /** Se puede empezar ahora: queda ronda, ya toca y hay textos para ella. */
    val canStart: Boolean get() = round != null && availableAt == null && plan is TrainingPlan.Ready
}

/**
 * Las rondas de línea base que ya se midieron, en orden, y lo que se entrenó después de la primera
 * (docs/10 §85b). Solo lee.
 *
 * **La contaminación no se guarda.** «Se entrenó entre las dos rondas» es un hecho de las sesiones que
 * hay en medio —cada una con su `startedAt` y su `plannedBy`—, así que una columna que lo repitiera podría
 * acabar diciendo lo contrario que ellas; el paquete de investigación (docs/03 §5) exporta las sesiones y
 * sus pasos, así que quien analice el efecto de práctica lo ve allí igual que aquí.
 */
class BaselineRounds(private val sessions: SessionRepository) {
    /** Las rondas medidas, de la más antigua a la más reciente. */
    suspend fun measured(): List<MeasuredBaseline> = sessions.observeAll().first()
        .filter { it.planKind == SessionPlanKind.BASELINE && !it.isOpen }
        .mapNotNull { session -> measuredBaselineOf(session, sessions.stepsOf(session.id)) }
        .sortedBy { it.measuredAt }

    /**
     * Si se entrenó entre [from] y [to]: alguna sesión libre o del programa empezada en medio. La línea
     * base, los experimentos y la transferencia no son entrenamiento y no contaminan, y tampoco leer un
     * libro en páginas (G578): es una sesión libre y no es práctica de nada que la línea base mida. La
     * regla es [isTraining], la misma que cuenta las sesiones del calendario de transferencia.
     *
     * [to] es la segunda ronda cuando ya está medida y «ahora» mientras no lo esté: lo que el efecto de
     * práctica de docs/10 §85b necesita es lo que se entrenó **entre las dos medidas**, y ese hecho no
     * desaparece cuando la segunda se hace —al revés, es entonces cuando hay una diferencia que leer
     * (docs/08 §4.4)—.
     */
    suspend fun contaminatedBetween(
        from: Instant,
        to: Instant,
    ): Boolean = sessions.observeAll().first().any {
        it.isTraining &&
            it.startedAt.isAfter(from) &&
            it.startedAt.isBefore(to)
    }
}

/**
 * El plan de la sesión de línea base (docs/10 §84d y §85b, docs/07 §6.2), como datos y
 * **sin escribir nada**: lo enseña la tarjeta del perfil (docs/07 §6) y lo escribe [StartTrainingSession],
 * como el de «Entrenar».
 *
 * **Los pasos** ([PlanSteps.baseline]): texto 1 en el modo 1 → sus preguntas → texto 2 en el modo 1 → sus
 * preguntas → campo visual → elemento distinto.
 *
 * **Los textos** son los del corpus reservados para la línea base (`reservedFor = BASELINE`, docs/06
 * §2.2) que **no se han leído**: los de la primera ronda se gastan al leerlos, y a la segunda le quedan
 * los otros dos (docs/10 §85b). Se toman dos de **géneros distintos** (§84b), en un orden estable —por
 * género y después por identificador—, y no se nombra ninguno en el código: cuál toca a cada ronda sale
 * de lo que queda sin leer, no de una lista de identificadores que el corpus podría cambiar.
 *
 * **La configuración congelada** es la del modo 1 de una columna y sin marcapasos (`conventionalPage`),
 * la misma para los dos textos y para los pasos que no leen: es la condición de control (docs/07 §2.4), y
 * las dos lecturas de una ronda y las dos rondas tienen que ser comparables entre sí. Los dos textos van
 * **sin `targetWpm`**: el ritmo lo pone quien lee, que es lo que se mide.
 *
 * **No pasa por [SuggestedStart]**: la línea base no pide velocidad a ningún bucket —no hay ninguno
 * todavía— ni admite sondeos, así que planificarla no barre las sesiones pendientes (G124) y se puede
 * pedir desde cualquier pantalla.
 */
@Suppress("LongParameterList") // los cuatro puertos que consulta, el corpus, el reloj, el léxico y las semillas
class PlanBaselineSession(
    private val texts: TextRepository,
    private val sessions: SessionRepository,
    private val settings: SettingsRepository,
    private val profiles: ProfileRepository,
    /** Para saber si queda alguna variante curada sin usar: sin ella la medida sale «sin medir». */
    private val curated: CuratedSource,
    private val clock: Clock,
    private val language: LanguageProfile,
    private val seeds: SeedSource,
    private val table: LevelTable = LevelTable(),
) {
    private val library = ObserveLibrary(texts, sessions)
    private val rounds = BaselineRounds(sessions)

    /** El plan de la ronda que toca. Falla si la línea base ya está hecha: no hay tercera ronda. */
    suspend operator fun invoke(): TrainingPlan {
        val progress = progress()
        return checkNotNull(progress.plan) { "la línea base ya está hecha: no hay más rondas (docs/10 §85b)" }
    }

    /** Dónde está la línea base y qué se haría ahora. */
    suspend fun progress(): BaselineProgress {
        val measured = rounds.measured()
        val first = measured.firstOrNull()
        val round = (measured.size + 1).takeIf { it <= BASELINE_ROUNDS }
        val availableAt = first
            ?.takeIf { measured.size < BASELINE_ROUNDS }
            ?.measuredAt
            ?.plus(BASELINE_ROUND_GAP)
            ?.takeIf { it.isAfter(clock.instant()) }
        val candidates = available()
        val picked = if (round == null) null else pick(candidates)
        return BaselineProgress(
            round = round,
            measured = measured,
            availableAt = availableAt,
            plan = if (round == null) null else plan(round, picked, candidates),
            measurable = picked != null && picked.all { curated.findUnused(it.segment) != null },
            contaminated = first != null &&
                rounds.contaminatedBetween(first.measuredAt, measured.getOrNull(1)?.measuredAt ?: clock.instant()),
            reservedUnread = candidates.size,
        )
    }

    private suspend fun plan(
        round: Int,
        picked: List<PlannedText>?,
        candidates: List<PlannedText>,
    ): TrainingPlan {
        val level = table[currentLevel()]
        if (picked == null) {
            return TrainingPlan.Missing(
                kind = SessionPlanKind.BASELINE,
                level = level,
                levelText = null,
                reading = null,
                // lo que **sirve**, no cuántos quedan: dos del mismo género valen por uno (docs/10 §84b)
                baseline = BaselineRequirement(
                    round,
                    BASELINE_TEXTS,
                    available = candidates.distinctBy { it.text.genre }.size,
                ),
            )
        }
        return TrainingPlan.Ready(SessionPlanKind.BASELINE, level, PlanSteps.baseline(picked, config()))
    }

    private suspend fun currentLevel(): Int = profiles.get(SessionLifecycle.LOCAL_PROFILE)?.currentLevel
        ?: error("el perfil ${SessionLifecycle.LOCAL_PROFILE} no tiene fila: la base no se sembró (docs/03 §2.8)")

    /**
     * La configuración congelada de las dos lecturas: la página del modo 1, de una columna y sin
     * marcapasos (docs/07 §2.4). La semilla de la alternancia del ORP se sortea como en cualquier lectura
     * (`PrepareReading`) aunque sobre una página el ORP no se dibuje: el snapshot describe los ajustes con
     * que se leyó, y una lectura del modo 1 libre guarda lo mismo.
     */
    private suspend fun config(): SessionConfigSnapshot {
        val prefs = settings.preferences.first().coherent()
        val seed = if (usesAbStrategy(prefs.orpEnabled, prefs.orpStrategyId)) seeds.nextSeed() else null
        return SessionConfigSnapshot.of(prefs, language.lexicon.id, orpAbSeed = seed)
            .conventionalPage(pacerWpm = null, columns = ConventionalColumns.ONE)
    }

    /** Los dos textos de la ronda, de géneros distintos; null si no quedan dos así. */
    private fun pick(candidates: List<PlannedText>): List<PlannedText>? {
        val genres = mutableSetOf<TextGenre>()
        val picked = candidates.filter { genres.add(it.text.genre) }.take(BASELINE_TEXTS)
        return picked.takeIf { it.size == BASELINE_TEXTS }
    }

    /**
     * Los textos reservados para la línea base que quedan: los del corpus con `reservedFor = BASELINE`,
     * de un solo trozo y **sin leer**, en orden estable. Leer uno lo gasta: por eso la tarjeta avisa antes
     * de empezar cuando la pasada no va a poder medirse (docs/06 §2.4).
     *
     * «Sin leer» es sin **ninguna** lectura empezada (`lastReadAt`), terminada o no: media lectura
     * contamina el texto como medida inicial igual que una entera, así que un paso de línea base
     * abandonado a mitad gasta su texto —la lectura lo marca al abrirse ([markStepStarted])— y la ronda
     * siguiente pasa al que quede. Es incómodo: un texto abierto por error se pierde, y con cuatro
     * reservados eso puede dejar la segunda ronda sin par. Se prefiere a medir en silencio sobre un texto
     * ya visto, que es lo que la línea base no puede permitirse (docs/10 §84b): la tarjeta dice cuántos
     * quedan de los que pide.
     */
    private suspend fun available(): List<PlannedText> = library().first()
        .filter { it.text.reservedFor == CorpusReservation.BASELINE.name && it.lastReadAt == null }
        .sortedWith(compareBy({ it.text.genre.name }, { it.text.id }))
        .mapNotNull { entry ->
            texts.segments(entry.text.id, SegmentKind.CHUNK).singleOrNull()?.let { only ->
                PlannedText(entry.text, only, chunkPosition = null)
            }
        }
}

/**
 * Escribe la línea base en el perfil al cerrarse su sesión (docs/10 §83b, docs/04 §6.2 y G102): el WPM,
 * la comprensión y cuándo se midió, que es de donde sale el prior de cada bucket sin estado
 * ([initialAdaptiveState]). Lo llama [ApplySessionOutcome], que corre una vez por sesión cerrada y tiene
 * su barrido para las que se quedaron sin aplicar.
 *
 * **Solo escribe una línea base medida** ([measuredBaselineOf]): con el corpus sin firmar (A5) la regla de
 * oro no admite sus preguntas, las dos lecturas quedan sin comprensión y el perfil **no** escribe nada.
 * Un WPM sin su comprensión no es un resultado (CLAUDE.md, regla 2) y el prior se construye con los dos
 * juntos, así que media línea base no es media referencia: es ninguna, y el perfil sigue diciendo «sin
 * hacer».
 *
 * **Y solo la primera vez**: la primera ronda es la referencia y la segunda mide el efecto de práctica
 * (docs/10 §85b), así que no la sustituye. Lo decide la base (`ProfileRepository.recordBaseline`), no lo
 * leído aquí.
 */
class RecordBaseline(private val profiles: ProfileRepository) {
    /** true si esta sesión escribió la línea base. */
    suspend operator fun invoke(
        profile: UserProfileRecord,
        session: SessionRecord,
        steps: List<SessionStepRecord>,
    ): Boolean {
        val measured = measuredBaselineOf(session, steps)
            ?.takeIf { profile.baselineMeasuredAt == null }
            ?: return false
        return profiles.recordBaseline(profile.id, measured.wpm, measured.comprehension, measured.measuredAt)
    }
}
