package app.lectio.domain

import app.lectio.core.model.AdaptiveBucket
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.GenreFamily
import app.lectio.core.model.ModeFamily
import app.lectio.core.model.QuestionType
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionRole
import app.lectio.core.model.SessionStepRecord
import app.lectio.engine.adaptive.LevelSession
import app.lectio.engine.adaptive.Observation
import app.lectio.engine.metrics.Comprehension
import app.lectio.engine.metrics.ScoredItem

/*
 * El adaptativo y los niveles **por pasos** (docs/04 §6.6, docs/04 §6): desde la v7 cada
 * lectura vive en su paso, con su texto, su modo, su configuración, su papel y su comprensión, y una
 * sesión con plan lee varias. Aquí está cómo los pasos de una sesión se vuelven buckets, observaciones
 * y sesiones que cuentan para un nivel. Lo leen igual el cierre (`ApplySessionOutcome`), la
 * reconstrucción (`ReconstructAdaptiveState`), el barrido (`ApplyPendingOutcomes`), la pantalla de
 * niveles (`ObserveLevelStatus`) y «Entrenar» (`PlanProgramSession`).
 *
 * En una sesión de un texto (`READING`) el paso 0 es el espejo de la sesión (`SessionStepRecord.mirrorOf`):
 * todo lo que se lee aquí de él —modo, género, papel, configuración, resultados— es lo de la sesión,
 * y por eso las sesiones de un texto dan exactamente lo que daban cuando esto leía la fila `session`.
 */

/**
 * El bucket de un paso (docs/10 §92b, docs/04 §6.6): el perfil de su sesión, la familia
 * del modo **del paso** y la del género del texto **del paso**. `null` si el modo no tiene familia —un
 * ejercicio, unas preguntas, el calentamiento— o si el paso no lee ningún texto.
 */
fun SessionStepRecord.bucketIn(session: SessionRecord): AdaptiveBucket? = textGenre?.let { genre ->
    ModeFamily.of(mode)?.let { family -> AdaptiveBucket(session.profileId, family, GenreFamily.of(genre)) }
}

/**
 * El WPM de un paso en el eje de su familia (docs/03 §6, `AdaptiveUpdateRecord.observedWpm`): el
 * **nominal** donde el ritmo lo impone la app —palabra a palabra, grupos y página con marcapasos—,
 * porque es la palanca que el controlador mueve; y el **real** en la página libre, donde nadie impone
 * ritmo y el nominal es 0.
 */
fun SessionStepRecord.observedWpm(family: ModeFamily): Double = when (family) {
    ModeFamily.WORD_BY_WORD, ModeFamily.CHUNKED, ModeFamily.PACED_PAGE -> nominalWpm.toDouble()
    ModeFamily.FREE_PAGE -> achievedWpm
}

/**
 * Si el paso está medido y dentro del análisis: su sesión cerrada, su comprensión medida y **el paso**
 * dentro del análisis (docs/04 §6.6: `excludedFromAnalysis` del paso, que quien lo cierra
 * calcula con su compleción, su timing, la calidad de su texto y el ahorro de batería de la sesión).
 * Una sesión abandonada a mitad conserva los pasos que ya se midieron.
 */
fun SessionStepRecord.isMeasuredIn(session: SessionRecord): Boolean =
    !session.isOpen && comprehension != null && !excludedFromAnalysis

/**
 * Si el paso fue un sondeo (docs/04 §6.5). El papel es del paso: el plan lo fija con el de su bucket
 * (`SuggestedStart`). Las filas anteriores a la v6 no lo fueron: el sondeo no existía.
 */
val SessionStepRecord.isProbe: Boolean
    get() = SessionRole.of(role) == SessionRole.PROBE

/**
 * Si la sesión alimenta la curva de sus buckets (docs/09 §12, G98): las libres y las del programa. La
 * línea base solo da el prior, que sale del perfil ([initialAdaptiveState]) y no de la curva; los
 * experimentos y la transferencia no dan nada, porque miden una condición que el adaptativo no
 * gobierna y contarlas movería en silencio las rachas, la curva y el objetivo del bucket.
 *
 * Por lo mismo no la alimenta el **texto continuo en columnas** ([readsInColumns]), aunque sea libre:
 * es la variante de docs/07 §4.1 que comprueba si lo entrenado se transfiere a otra maquetación, y con
 * renglones de unos 18 caracteres su velocidad no es la del modo 1 con que comparte bucket, la página
 * libre (revisión de E1).
 *
 * Estas sesiones pasan igual por el controlador, sin observación ([SessionObservations]): como
 * `NOT_MEASURED` solo mueven la fatiga, que es de la persona (G111), y el barrido no necesita
 * tratarlas aparte, ni dejarlas fuera y que `closedWithoutOutcome` las devuelva siempre.
 */
val SessionRecord.feedsCurve: Boolean
    get() = (plannedBy == SessionOrigin.FREE || plannedBy == SessionOrigin.LEVEL_PROGRAM) && !readsInColumns

/**
 * Los pasos de una sesión, del repositorio. Una sesión de un texto sin su paso 0 guardado —no debería
 * haberla: lo escriben la migración a la v7 y el repositorio en la misma transacción que la sesión— se
 * lee con su espejo, que es lo que el paso 0 sería; así el barrido (`ApplyPendingOutcomes`), que para no
 * leer la base por cada sesión pendiente de un texto usa el espejo, y el cierre ven los mismos buckets.
 */
suspend fun SessionRepository.stepsFor(session: SessionRecord): List<SessionStepRecord> = stepsOf(session.id).ifEmpty {
    if (session.planKind == SessionPlanKind.READING) listOf(SessionStepRecord.mirrorOf(session)) else emptyList()
}

/**
 * Los pasos de [session] que **observan** (docs/04 §6.6): los de lectura —con bucket— que
 * tienen preguntas inmediatas, por `stepIndex`. En una sesión con plan, los que un paso de preguntas
 * inmediatas nombra (`aboutStepIndex` con `delayBucket = IMMEDIATE`), se respondieran o no: el plan no
 * cambia, y los buckets que toca una sesión tampoco. En una de un texto, su paso 0, con cuestionario o
 * sin él, como la sesión antes de la v7. Los de lectura sin preguntas —el 1 y el 7 de la completa— no
 * observan: leen al objetivo de su bucket y no lo mueven.
 */
fun observingSteps(
    session: SessionRecord,
    steps: List<SessionStepRecord>,
): List<SessionStepRecord> {
    val asked = steps.filter { it.delayBucket == DelayBucket.IMMEDIATE }.mapNotNull { it.aboutStepIndex }.toSet()
    val mirrored = session.planKind == SessionPlanKind.READING
    return steps
        .filter { it.bucketIn(session) != null && (it.stepIndex in asked || (mirrored && it.stepIndex == MIRROR)) }
        .sortedBy { it.stepIndex }
}

/**
 * Los buckets que toca [session] (docs/04 §6.6), en el orden de su primer paso que observa:
 * uno por cada combinación de familia de modo y de género de sus pasos que observan. Vacía si no toca
 * ninguno —ningún paso que observe tiene familia—: entonces no hay adaptativo para ella, aunque cuente
 * para el perfil.
 */
fun adaptiveBucketsOf(
    session: SessionRecord,
    steps: List<SessionStepRecord>,
): List<AdaptiveBucket> = observingSteps(session, steps).mapNotNull { it.bucketIn(session) }.distinct()

/**
 * Lo que una sesión aporta a uno de sus buckets (docs/04 §6.2, docs/04 §6.6).
 *
 * @property snapshot la configuración congelada con que se leyó en el bucket: la del primer paso que
 *   observa en él, de la que el controlador lee los umbrales y la *k*. En una sesión de un texto, la suya.
 * @property observations en el orden de sus pasos, y **el par, una sola**: dos pasos del mismo bucket
 *   al mismo WPM del plan (`targetWpm`) juntan sus respuestas y su peso. Vacía si ninguno se midió,
 *   quedó fuera del análisis o su sesión no alimenta la curva ([feedsCurve]).
 * @property observedSteps los `stepIndex` de los pasos que entraron en [observations].
 * @property comprehensionRaw la bruta del bucket, la que se compara con los umbrales de §6.3 y se
 *   guarda en `lastComprehension`: la de sus pasos observados juntos (la de un paso solo, la suya).
 *   `null` sin observaciones.
 * @property comprehensionCorrected la corregida de lo mismo, para el registro del ajuste.
 */
class BucketObservations(
    val bucket: AdaptiveBucket,
    val snapshot: SessionConfigSnapshot,
    val observations: List<Observation>,
    val observedSteps: Set<Int>,
    val comprehensionRaw: Double?,
    val comprehensionCorrected: Double?,
) {
    /** Lo que las observaciones pesan juntas: los ítems que puntuaron. */
    val weight: Double get() = observations.sumOf { it.weight }

    /**
     * El WPM del registro del ajuste (`observedWpm`, que marca las filas con observación): el de la
     * observación si hay una, que es lo de siempre y lo del par; si hubiera varias a WPM distintos
     * (G113), su media ponderada por el peso, que resume y no sustituye: el historial de la curva vuelve
     * a sacarlas de los pasos. `null` sin observaciones.
     */
    val observedWpm: Double?
        get() = when (observations.size) {
            0 -> null
            1 -> observations.single().wpm
            else -> observations.sumOf { it.wpm * it.weight } / weight
        }
}

/**
 * Las observaciones de los pasos de una sesión, por bucket (docs/04 §6.2, docs/04 §6.6).
 *
 * **La observación es el paso de lectura con preguntas inmediatas** ([observingSteps]), medido y dentro
 * del análisis ([isMeasuredIn]), de una sesión que alimenta la curva ([feedsCurve]): el WPM del paso en
 * el eje de su familia, su comprensión corregida y, como peso, sus respuestas inmediatas que puntúan
 * ([QuestionRepository.scoringAnswersOf]). No es observación, sin fingir lo contrario, un paso sin eje
 * o sin peso: un WPM que no es positivo —una página libre sin tiempo activo— o ninguna respuesta que
 * puntúe no describen cómo se leyó, y el motor rechaza una observación así.
 *
 * **El par es una sola observación**: dos pasos del mismo bucket con el mismo WPM del plan (`targetWpm`;
 * los bloques 4 y 5 de docs/07 §7.1) juntan sus respuestas y su peso. Es exacto en el WPM, no una
 * aproximación: los dos se leyeron al mismo, y juntarlos no promedia velocidades; su comprensión es la
 * de sus respuestas puntuadas juntas, como un cuestionario de seis ([comprehensionOf]). Cuenta una para
 * las 8 observaciones de la curva: es una lectura a un WPM en dos trozos, con y sin ORP. Los pasos sin
 * WPM del plan —el paso 0 de una sesión de un texto, los migrados, los de ritmo libre— no se juntan con
 * nada.
 *
 * **El sondeo es del bucket**: el motor exige que las observaciones de una actualización sean todas de
 * sondeo o ninguna, y el plan pone el mismo papel a todos los pasos de un bucket. Si uno lo fuera y otro
 * no, el bucket entra como sondeo: una sesión que leyó a propósito por encima del techo no tiene que
 * mover las rachas de §6.3 con esa comprensión.
 */
class SessionObservations(private val questions: QuestionRepository) {

    /** Lo que [session] aporta a cada bucket que toca, en el orden de [adaptiveBucketsOf]. */
    suspend fun of(
        session: SessionRecord,
        steps: List<SessionStepRecord>,
    ): List<BucketObservations> = observingSteps(session, steps)
        .groupBy { requireNotNull(it.bucketIn(session)) }
        .map { (bucket, inBucket) -> observe(session, bucket, inBucket) }

    /**
     * Lo que [session] aporta a [bucket]: lo que leen el historial del cierre y la reconstrucción para
     * una sesión que dejó ajuste en él. Sin pasos que observen en él, nada, con la configuración de la
     * sesión.
     */
    suspend fun of(
        session: SessionRecord,
        steps: List<SessionStepRecord>,
        bucket: AdaptiveBucket,
    ): BucketObservations {
        val inBucket = observingSteps(session, steps).filter { it.bucketIn(session) == bucket }
        return if (inBucket.isEmpty()) {
            BucketObservations(bucket, session.config, emptyList(), emptySet(), null, null)
        } else {
            observe(session, bucket, inBucket)
        }
    }

    /**
     * La comprensión bruta de cada **lectura** medida de [session] ([isMeasuredIn]), con el par junto:
     * la de un paso solo, la guardada en él; la de dos pasos del mismo bucket al mismo WPM del plan, la
     * de sus respuestas inmediatas juntas, como en su observación. Es de la que sale la mejor
     * comprensión del perfil (docs/03 §2.8, `ApplySessionOutcome`): con tres ítems por paso, el mejor de
     * los dos pasos del par por separado da un porcentaje con una resolución que no hay
     * (docs/06 §7) —y el máximo de dos medidas ruidosas la infla—, y para el adaptativo el
     * par es una sola medida. No depende de que la sesión alimente la curva: la línea base también
     * cuenta para el perfil. Una lectura con pasos juntos y sin respuestas que puntúen no da nada.
     */
    suspend fun readingComprehensions(
        session: SessionRecord,
        steps: List<SessionStepRecord>,
    ): List<Double> = steps.filter { it.isMeasuredIn(session) }
        .groupBy { PairKey.of(it, it.bucketIn(session)) }
        .values
        .mapNotNull { reading ->
            reading.singleOrNull()?.comprehension
                ?: joined(
                    reading.flatMap { questions.scoringAnswersOf(session.id, it.stepIndex) },
                    reading.first().config.questionTypeWeights,
                )?.raw
        }

    private suspend fun observe(
        session: SessionRecord,
        bucket: AdaptiveBucket,
        steps: List<SessionStepRecord>,
    ): BucketObservations {
        val family = bucket.modeFamily
        val snapshot = steps.first().config
        val weights = snapshot.questionTypeWeights
        val measured = steps.takeIf { session.feedsCurve }.orEmpty().mapNotNull { measure(session, it, family) }
        val probe = measured.any { it.step.isProbe }
        val observations = measured.groupBy { PairKey.of(it.step, bucket) }.values
            .map { it.toObservation(probe, weights) }
        val comprehension = measured.takeIf { it.isNotEmpty() }?.let { comprehensionOf(it, weights) }
        return BucketObservations(
            bucket = bucket,
            snapshot = snapshot,
            observations = observations,
            observedSteps = measured.map { it.step.stepIndex }.toSet(),
            comprehensionRaw = comprehension?.raw,
            comprehensionCorrected = comprehension?.corrected,
        )
    }

    private suspend fun measure(
        session: SessionRecord,
        step: SessionStepRecord,
        family: ModeFamily,
    ): Measured? {
        val raw = step.comprehension
        val corrected = step.comprehensionCorrected
        val stored = if (raw != null && corrected != null) StepComprehension(raw, corrected) else null
        val wpm = step.observedWpm(family)
        if (!step.isMeasuredIn(session) || stored == null || wpm <= 0.0) return null
        val answers = questions.scoringAnswersOf(session.id, step.stepIndex)
        return answers.takeIf { it.isNotEmpty() }?.let { Measured(step, wpm, stored, it) }
    }

    /** Un paso medido: su WPM en el eje, su comprensión guardada y sus respuestas inmediatas que puntúan. */
    private class Measured(
        val step: SessionStepRecord,
        val wpm: Double,
        val comprehension: StepComprehension,
        val answers: List<ScoringAnswer>,
    )

    private class StepComprehension(
        val raw: Double,
        val corrected: Double,
    )

    /** Qué pasos van juntos: los del mismo bucket y el mismo WPM del plan; uno sin los dos, solo. */
    private data class PairKey(
        val bucket: AdaptiveBucket?,
        val targetWpm: Int?,
        val loneStep: Int?,
    ) {
        companion object {
            fun of(
                step: SessionStepRecord,
                bucket: AdaptiveBucket?,
            ): PairKey = step.targetWpm?.takeIf { bucket != null }?.let { PairKey(bucket, it, null) }
                ?: PairKey(null, null, step.stepIndex)
        }
    }

    /**
     * Una observación de unos pasos al mismo WPM: el suyo —con varios a WPM distintos, que el par no
     * es, la media ponderada—, su comprensión junta y la suma de sus pesos.
     */
    private fun List<Measured>.toObservation(
        probe: Boolean,
        weights: Map<QuestionType, Double>,
    ): Observation {
        val weight = sumOf { it.answers.size }
        val wpm = if (all { it.wpm == first().wpm }) first().wpm else sumOf { it.wpm * it.answers.size } / weight
        return Observation(wpm, comprehensionOf(this, weights).corrected, weight.toDouble(), probe)
    }

    /**
     * La comprensión de unos pasos juntos. La de un paso solo es **la guardada** en él, la que enseña
     * el resumen: en una sesión de un texto, la de la sesión, como siempre; en una con plan, la de sus
     * inmediatas, porque la retención no reescribe la lectura (`SessionWriteRules.requireQuestionStep`),
     * y así sale de las mismas respuestas que la del par. La de varios es la de sus
     * respuestas juntas, puntuadas como las puntúa `ScoreAnswers` —con los pesos por tipo que congeló
     * el bucket ([weights], los del snapshot de su primer paso, docs/10 §81d) y la *k* de la primera—:
     * ni la media de las brutas ni la de las corregidas, que pesarían cada paso por su recuento y no
     * por sus tipos.
     */
    private fun comprehensionOf(
        measured: List<Measured>,
        weights: Map<QuestionType, Double>,
    ): StepComprehension {
        measured.singleOrNull()?.let { return it.comprehension }
        return checkNotNull(joined(measured.flatMap { it.answers }, weights)) {
            "unos pasos con respuestas que puntúan tienen comprensión"
        }
    }

    /** Unas respuestas que puntúan, juntas, como las puntúa `ScoreAnswers`; `null` si no hay ninguna. */
    private fun joined(
        answers: List<ScoringAnswer>,
        weights: Map<QuestionType, Double>,
    ): StepComprehension? = answers.firstOrNull()?.let { first ->
        Comprehension.of(answers.map { ScoredItem(it.type, it.isCorrect) }, first.optionCount, weights)
            ?.let { StepComprehension(it.raw, it.corrected) }
    }
}

// --- niveles (docs/07 §6, docs/04 §6.6) ---

/**
 * Si el paso cuenta para el nivel que planificó su sesión (docs/07 §6, docs/10 §118b): el paso cuya
 * comprensión es la del nivel (`forLevel`: el 8 de la completa, el 2 de la corta, el 0 de una sesión
 * de un texto del programa), de una sesión del programa con su nivel, medido y dentro del análisis
 * ([isMeasuredIn]), con el género de su texto, y no un sondeo, que lee por encima del techo a propósito
 * y no mide el nivel. Es **el** filtro, escrito una vez: lo aplican `ApplySessionOutcome` al cerrar cada
 * sesión, `ObserveLevelStatus` para la pantalla de niveles y `PlanProgramSession` para los géneros que
 * ya cuentan; si uno de los tres contara otra cosa, el perfil y el resumen dirían dos cosas del mismo nivel.
 */
fun SessionStepRecord.countsForLevelIn(session: SessionRecord): Boolean = forLevel &&
    session.plannedBy == SessionOrigin.LEVEL_PROGRAM &&
    session.levelId != null &&
    isMeasuredIn(session) &&
    !isProbe &&
    textGenre != null

/** Un paso `forLevel` con su sesión: lo que los niveles cuentan. */
data class LevelStep(
    val session: SessionRecord,
    val step: SessionStepRecord,
) {
    /** [countsForLevelIn]. */
    val counts: Boolean get() = step.countsForLevelIn(session)
}

/**
 * Los pasos que cuentan para un nivel, tal como los lee `LevelProgression`: su comprensión bruta y el
 * género de su texto, en orden —por el comienzo de su sesión y, dentro de ella, por paso—, el más
 * reciente al final.
 */
fun List<LevelStep>.toLevelSessions(): List<LevelSession> = filter { it.counts }
    .sortedWith(compareBy<LevelStep> { it.session.startedAt }.thenBy { it.step.stepIndex })
    .map { LevelSession(requireNotNull(it.step.comprehension), requireNotNull(it.step.textGenre)) }

/**
 * La racha para proponer bajar de [levelId] (docs/10 §91 ✅, docs/07 §6 «Bajar»: «tres sesiones del
 * programa **seguidas**», `DemotionRule`): de los pasos que cuentan ([LevelStep.counts]) de **todos** los
 * niveles, en el mismo orden que [toLevelSessions] —por el comienzo de su sesión y, dentro de ella, por
 * paso—, la cola de los que son de [levelId]. El primero de otro nivel la corta: una sesión del programa
 * en el 2 entre dos malas del 3 hace que no sean seguidas. La lista tiene que traer los pasos de todos
 * los niveles; con los de uno solo, la racha sería la de antes, la del nivel.
 *
 * Un paso que no cuenta —sin medir, fuera del análisis, un sondeo— no corta la racha, igual que dentro
 * del nivel: no es una sesión que el nivel lea.
 */
fun List<LevelStep>.demotionStreakOf(levelId: Int): List<LevelStep> = filter { it.counts }
    .sortedWith(compareBy<LevelStep> { it.session.startedAt }.thenBy { it.step.stepIndex })
    .takeLastWhile { it.session.levelId == levelId }

/**
 * Los pasos `forLevel` de las sesiones que el programa planificó en [levelId] (`ofLevel`), con su
 * sesión, cuenten o no: quien los lee filtra con [LevelStep.counts].
 */
suspend fun SessionRepository.levelStepsOf(levelId: Int): List<LevelStep> = ofLevel(levelId).flatMap { session ->
    stepsFor(session).filter { it.forLevel }.map { LevelStep(session, it) }
}

private const val MIRROR = SessionStepRecord.MIRROR_STEP
