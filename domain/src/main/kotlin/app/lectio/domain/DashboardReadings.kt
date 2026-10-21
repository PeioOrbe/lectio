package app.lectio.domain

import app.lectio.core.model.AdaptiveBucket
import app.lectio.core.model.BlockKind
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.ImportProvenance
import app.lectio.core.model.ModeFamily
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionRole
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepStatus
import app.lectio.core.model.TextGenre
import app.lectio.engine.metrics.ScoreFormula
import java.time.Instant
import kotlin.math.roundToInt

/*
 * La unidad del panel (docs/07 §8.1–§8.3, fase 7): **la lectura**, que es un paso que leyó un texto y
 * empezó, y no la fila de la sesión (docs/04 §6.6, G90). Una sesión completa lee en cuatro
 * modos y cada lectura cuenta en el suyo.
 *
 * Aquí está el único sitio donde una lectura se clasifica, y el tipo que sale de la clasificación es lo
 * que hace cumplir P1 (docs/00) sin depender de que nadie se acuerde: los números de una lectura solo
 * existen dentro de [DashboardReading.Measured], que **no se puede construir sin su comprensión**. Una
 * lectura sin comprensión medida es un [DashboardReading.Omitted], que no tiene ningún WPM que pintar, y
 * una del par es un [DashboardReading.Counted], que tiene aciertos y ningún porcentaje.
 *
 * Lo que este fichero **no** hace: ni medias, ni curvas, ni gráficos. Eso son `DashboardChart.kt`,
 * `DashboardCards.kt` y `DashboardRetention.kt`, que parten todos de esta clasificación.
 */

/** Por qué una lectura no aporta ningún número al panel (docs/07 §8.3: un gráfico dice lo que no dibuja). */
enum class ReadingOmission {
    /**
     * No hay comprensión medida: la lectura no tuvo preguntas —las fijaciones y los grupos de la
     * completa— o las tuvo y no se respondieron. Es «sin medir» y **nunca un 0** (docs/00 P1).
     */
    NOT_MEASURED,

    /**
     * La lectura está fuera del análisis (`session_step.excludedFromAnalysis`): no se completó, su
     * timing no vale, su texto se extrajo mal, la sesión corría con ahorro de batería o su trozo ya tenía
     * palabras leídas en páginas antes de empezarla (G676). Se mide igual y **no entra en ninguna media** (G57).
     */
    EXCLUDED_FROM_ANALYSIS,

    /**
     * Tiene comprensión y **velocidad efectiva no**, que hoy no puede pasar —`StepQuestions.scored` las
     * escribe juntas— y en una fila migrada sería una incoherencia. Se dice en vez de multiplicar por
     * nuestra cuenta: recalcular la velocidad efectiva con la fórmula de hoy cambiaría el número de una
     * lectura antigua sin avisar (docs/03 §6).
     */
    NO_EFFECTIVE_SPEED,
}

/**
 * Lo que toda lectura sabe de sí misma, mida o no: de dónde viene y a qué velocidad se leyó. **Ningún
 * campo de aquí es un resultado de comprensión**, y por eso puede ir en una lectura omitida.
 *
 * Los dos WPM que lleva están juntos a propósito y significan cosas distintas (docs/10 §179a):
 * [requestedWpm] es un **control** —lo que se pidió— y se puede enseñar solo; [achievedWpm] y [axisWpm]
 * son resultados y solo salen dentro de [DashboardReading.Measured].
 */
data class ReadingContext(
    val sessionId: String,
    val stepIndex: Int,
    /**
     * Cuándo terminó la lectura, o cuándo empezó si no llegó a cerrarse: el eje de tiempo de las series
     * del panel. Reloj de pared, porque es lo único con lo que se ordenan sesiones de meses distintos.
     */
    val at: Instant,
    val mode: ReadingMode,
    /** La variante del modo 1 en dos columnas (docs/10 §119c): fila propia en todo lo que separe por modo (G90). */
    val inColumns: Boolean,
    val genre: TextGenre,
    /**
     * Su bucket (docs/10 §92b), o null si su modo no tiene familia —`ADAPTIVE`, la exploración— y por
     * tanto la lectura no pertenece a ninguna curva.
     */
    val bucket: AdaptiveBucket?,
    val textId: String,
    /**
     * La dificultad congelada del **trozo** que leyó (docs/03 §6), con la que se equiparan dos lecturas.
     * null = no se congeló la del trozo (los pasos migrados y el paso 0 de una lectura de un texto): no
     * es «da igual», es que no se sabe, y quien equipara la deja fuera y lo dice.
     */
    val segmentDifficulty: Double?,
    /** Con qué fórmula se midió [segmentDifficulty]: dos fórmulas distintas no se comparan entre sí. */
    val difficultyFormulaId: String?,
    val planKind: SessionPlanKind,
    val plannedBy: SessionOrigin,
    /** Un sondeo lee por encima del techo a propósito (docs/04 §6.5); null en las filas anteriores a la v6. */
    val role: SessionRole?,
    /**
     * El WPM que se **pidió**: el del plan, o el nominal de la lectura si no hay plan. **Es un control y
     * no un resultado**, así que puede enseñarse sin comprensión (docs/10 §179a), y es el eje de la
     * tarjeta de retrocesos. null en una página libre sin marcapasos: ahí nadie pidió ninguna velocidad,
     * y un 0 en ese eje diría que se pidió leer a cero.
     */
    val requestedWpm: Int?,
    /**
     * El WPM en el eje de su bucket (docs/03 §6): el nominal donde la app impone el ritmo y el real en
     * la página libre. null sin bucket, o si sale no positivo —una página libre sin tiempo activo—, que
     * es una lectura que no dice a qué velocidad se leyó.
     */
    val axisWpm: Double?,
    val achievedWpm: Double,
    val backtrackCount: Int,
    val wordsPresented: Int,
    val activeMillis: Long,
    /**
     * La *k* que congeló el paso (`SessionConfigSnapshot.optionCount`): con la que se corrigió su
     * comprensión por azar y con la que hay que convertir el objetivo para compararlo con ella (docs/04
     * §6.2, docs/10 §175a). Va aquí y no se toma de los ajustes de hoy porque una *k* cambiada después
     * haría que el objetivo convertido no casara con esta lectura.
     */
    val optionCount: Int,
    /**
     * Con qué fórmula se calculó la velocidad efectiva de este paso (`session_step.scoreFormulaId`,
     * docs/04 §7.2). Las dos que se pueden elegir en Ajustes (docs/10 §122d) dan **números distintos del
     * mismo par de velocidad y comprensión**: con comprensión corregida 0,50, `chance_corrected_v1` da
     * `wpm × 0,50` y `thresholded_v1` la penaliza por estar debajo de su suelo. Va en el contexto y no se
     * toma de los ajustes de hoy por lo mismo que [optionCount]: cambiar la fórmula en Ajustes no cambia el
     * número que guardó una lectura antigua, así que promediar las dos juntas movería la serie por un
     * ajuste y no por el lector, que es lo que `SessionConfigSnapshot` existe para evitar.
     *
     * [ScoreFormula.NONE] es el centinela de las filas sin comprensión medida, y en una lectura medida
     * —una fila migrada, o el espejo de una sesión que no lo guardó— significa **no se sabe con cuál**.
     */
    val scoreFormulaId: String = ScoreFormula.NONE,
) {
    /**
     * Retrocesos por cada 100 palabras (docs/07 §8.2). null sin palabras presentadas: dividir por cero
     * daría infinito y un 0 diría «no retrocedió», que de una lectura sin palabras no es verdad.
     */
    val backtracksPer100Words: Double?
        get() = if (wordsPresented > 0) backtrackCount * WORDS_PER_UNIT / wordsPresented else null

    /**
     * Si fue un sondeo (docs/04 §6.5): lee al 115 % de la sostenible a propósito, con la comprensión que
     * eso cueste, y **no describe el punto de operación**.
     *
     * **Quién lo lee, porque un indicador que no lee nadie es peor que no tenerlo**: las medias que
     * describen el punto de operación lo dejan fuera y lo cuentan aparte —hoy, «Comparación de modos»
     * ([ModeComparisonCard.probes])—, con el mismo criterio con el que los niveles no cuentan los sondeos
     * (docs/04 §6.6). Las dispersiones sí los dibujan, y ahí sirve para marcarlos. Lo que no hace es
     * sacarlos de la curva: la observación de un sondeo entra en el ajuste (§6.5), y el gráfico de §8.1
     * dibuja lo que la curva vio.
     */
    val isProbe: Boolean get() = role == SessionRole.PROBE

    /**
     * Si se sabe **con qué fórmula** se midió [segmentDifficulty]. Dos dificultades de fórmulas distintas no
     * se comparan entre sí (docs/03 §2.1), y dos de fórmula desconocida tampoco: no es que dé igual, es que
     * no se sabe si están en la misma escala. Son dos casos, y los dos dicen lo mismo: [difficultyFormulaId]
     * nulo —la fila no lo guardó— y el centinela [ImportProvenance.UNKNOWN] de las filas anteriores a la
     * versión 3 de la base (docs/03 §4).
     */
    val difficultyFormulaKnown: Boolean
        get() = difficultyFormulaId != null && difficultyFormulaId != ImportProvenance.UNKNOWN

    /**
     * Si se sabe **con qué fórmula** se calculó la velocidad efectiva ([scoreFormulaId]). Es la misma
     * pregunta que [difficultyFormulaKnown] hace de la dificultad, y por el mismo motivo: dos números de
     * fórmulas distintas no se comparan entre sí, y dos de fórmula desconocida tampoco, porque no se sabe
     * si están en la misma escala.
     */
    val scoreFormulaKnown: Boolean get() = scoreFormulaId != ScoreFormula.NONE

    private companion object {
        const val WORDS_PER_UNIT = 100.0
    }
}

/**
 * Una lectura del panel, ya clasificada. **Sellado y no un par de nulos**: un nulo se pierde con un
 * `mapNotNull` sin que nada avise, y un `when` sobre esto no compila sin la rama que dice qué se hace
 * con lo que no midió. Es la misma decisión que [RetentionCurvePoint], por el mismo motivo.
 */
sealed interface DashboardReading {
    val context: ReadingContext

    /**
     * Midió: tiene comprensión, está dentro del análisis y sus ítems llegan al suelo de cuatro (G51).
     * **Es el único tipo con números de resultado**, y los lleva todos juntos: no hay forma de sacar de
     * aquí un WPM sin su comprensión, que es lo que docs/07 §8.3 prohíbe «ni en tarjetas, ni en
     * gráficos, ni en resúmenes».
     *
     * @property comprehensionRaw 0..1, la que se enseña (docs/10 §175a).
     * @property comprehensionCorrected 0..1, descontado el azar: la escala en la que se ajusta la curva.
     * @property effectiveWpm `wpm × comprensión` con la fórmula que congeló la sesión (docs/04 §7.2),
     *   leída de la fila y no recalculada.
     * @property scoredItems los ítems que la midieron; **null = la fila no lo dice** (el paso 0 de una
     *   lectura de un texto, que no tiene paso de preguntas del que leerlo). No se inventa un número:
     *   docs/07 §8 resuelve ese caso diciendo que su comprensión solo existe con cuatro o más, porque ni
     *   el generador ni Ajustes bajan de ahí, así que cuenta como medida.
     */
    data class Measured(
        override val context: ReadingContext,
        val comprehensionRaw: Double,
        val comprehensionCorrected: Double,
        val effectiveWpm: Double,
        val scoredItems: Int?,
    ) : DashboardReading

    /**
     * Se midió con **menos de cuatro ítems** (G51): los tres de un paso del par (docs/06 §7). Su
     * resultado es el dato y no es una medida por sí solo, así que se enseña en **recuento** —«2 de 3»—
     * y **no entra en ninguna media, ni en ninguna dispersión, ni en la curva** (docs/07 §8). Y no se
     * cuenta como «sin medir»: se respondió.
     *
     * No tiene porcentaje ni velocidad efectiva a propósito. Si los tuviera, alguien los pintaría.
     */
    data class Counted(
        override val context: ReadingContext,
        val correctItems: Int,
        val scoredItems: Int,
    ) : DashboardReading

    /** No aporta ningún número, y [why] dice por qué (docs/07 §8.3). */
    data class Omitted(
        override val context: ReadingContext,
        val why: ReadingOmission,
    ) : DashboardReading
}

/**
 * Lo que un agregado **no** dibuja, con el motivo de cada lectura que dejó fuera: «un gráfico que calla
 * lo que no dibuja es el tipo de silencio que docs/07 §8.3 prohíbe».
 *
 * [inCount] son las del par: no están dibujadas y **no son «sin medir»**, así que se cuentan aparte de
 * las dos omisiones, como en las estadísticas de docs/07 §8.
 */
data class LeftOutReadings(
    val notMeasured: Int = 0,
    val excludedFromAnalysis: Int = 0,
    val noEffectiveSpeed: Int = 0,
    val inCount: Int = 0,
    /**
     * Midió, y **no se sabe a qué velocidad**: sin WPM en el eje de su bucket (`ReadingContext.axisWpm`
     * nulo), que es una página libre sin tiempo activo. No lo pone [of], porque no es una propiedad de la
     * clasificación sino de lo que un eje concreto necesita: lo cuenta quien dibuja ese eje.
     */
    val noSpeedAxis: Int = 0,
) {
    val total: Int get() = notMeasured + excludedFromAnalysis + noEffectiveSpeed + inCount + noSpeedAxis

    val isEmpty: Boolean get() = total == 0

    companion object {
        /** Lo que [readings] deja fuera: las medidas no cuentan aquí, las demás sí, cada una en su casilla. */
        fun of(readings: List<DashboardReading>): LeftOutReadings = LeftOutReadings(
            notMeasured = readings.count { it.omits(ReadingOmission.NOT_MEASURED) },
            excludedFromAnalysis = readings.count { it.omits(ReadingOmission.EXCLUDED_FROM_ANALYSIS) },
            noEffectiveSpeed = readings.count { it.omits(ReadingOmission.NO_EFFECTIVE_SPEED) },
            inCount = readings.count { it is DashboardReading.Counted },
        )

        private fun DashboardReading.omits(why: ReadingOmission) = this is DashboardReading.Omitted &&
            this.why == why
    }
}

/**
 * Una tendencia del panel, con el suelo de docs/07 §8.3: **«No muestra tendencias con menos de 5
 * puntos»**. Sellado para que la rama sin datos tenga que escribirse: es la que dice «aún no hay datos
 * suficientes para una tendencia».
 *
 * Describe la serie y **no dice si eso es mejorar** ni por qué (P2), y no trae ni coeficiente de
 * correlación ni valor p: con cinco puntos serían ruido con tres decimales y docs/10 §131 recomienda no
 * dar un valor p con N = 1.
 */
sealed interface DashboardTrend {
    /**
     * La recta de mínimos cuadrados sobre el **orden** de los puntos, de su valor en el primero ([from])
     * a su valor en el último ([to]). Sobre el orden y no sobre el tiempo: las sesiones no están
     * repartidas por igual en el calendario, y una recta contra los días le daría todo el peso a un
     * parón de tres semanas.
     */
    data class Line(
        val from: Double,
        val to: Double,
        val points: Int,
    ) : DashboardTrend

    /** Menos de [MIN_POINTS]: se enseñan los puntos y se dice cuántos hay. */
    data class NotEnoughPoints(val points: Int) : DashboardTrend

    companion object {
        /** El suelo de docs/07 §8.3. */
        const val MIN_POINTS = 5

        /** La recta sobre [values] en su orden, o [NotEnoughPoints] si no llegan a [MIN_POINTS]. */
        fun of(values: List<Double>): DashboardTrend {
            if (values.size < MIN_POINTS) return NotEnoughPoints(values.size)
            val n = values.size
            val meanX = (n - 1) / 2.0
            val meanY = values.average()
            val sxx = values.indices.sumOf { (it - meanX) * (it - meanX) }
            val sxy = values.indices.sumOf { (it - meanX) * (values[it] - meanY) }
            val slope = sxy / sxx
            return Line(from = meanY - slope * meanX, to = meanY + slope * (n - 1 - meanX), points = n)
        }
    }
}

/**
 * Si el modo mide retrocesos (docs/07 §8.2: «Solo de los modos del lector RSVP»).
 *
 * El modo 1 y su marcapasos **no los miden**, y sus marcas de relectura (`REREAD_MARK`, docs/07 §3 y
 * §7.4) no son retrocesos: son una anotación del lector sobre el papel, no un salto atrás que el
 * presentador haya tenido que dar. Contarlas juntas daría una tarjeta en la que la condición de control
 * sale siempre en el 0, como si no retrocediera nunca.
 *
 * El `when` es exhaustivo a propósito, como [ModeFamily.of]: un modo nuevo no compila hasta que diga si
 * los mide.
 */
val ReadingMode.measuresBacktracks: Boolean
    get() = when (this) {
        ReadingMode.RSVP,
        ReadingMode.RSVP_ORP,
        ReadingMode.CHUNKED,
        ReadingMode.GUIDED_FIXATIONS,
        -> true

        ReadingMode.CONVENTIONAL,
        ReadingMode.CONVENTIONAL_PACED,
        ReadingMode.SPEED_TEST,
        ReadingMode.SKIMMING,
        ReadingMode.PERIPHERAL_DRILL,
        ReadingMode.COMPREHENSION_TEST,
        ReadingMode.ADAPTIVE,
        // en páginas no hay retroceso que contar: se pasa la página atrás, y eso no es una medida (G576)
        ReadingMode.COMFORT,
        -> false
    }

/**
 * Todas las lecturas del historial, clasificadas, de la más antigua a la más reciente.
 *
 * [sessions] son las de [SessionRepository.observeAll] y [steps] los de
 * [DashboardRepository.observeSteps]. Una lectura es un paso que **nombra un texto y empezó**: el mismo
 * criterio que la biblioteca y la ficha (`observeReadingsOf`), porque un paso del plan que no empezó no
 * se leyó nunca. De una sesión [SessionPlanKind.READING] sale su paso 0, espejo de ella, y si **ese** paso
 * no estuviera guardado se repone desde la sesión: se repone por `stepIndex` y no cuando la sesión no tiene
 * ningún paso guardado, que es lo que hacía un `ifEmpty` y lo que hace [stepsFor]. La diferencia no es
 * teórica: una lectura de un texto con su sonda de retención guardada como paso 1 y sin su paso 0 tiene la
 * lista llena, y con `ifEmpty` la **lectura entera** desaparecía del panel sin que nada dijera «sin medir»,
 * que es justo lo que docs/07 §8.3 no admite. Un paso 0 guardado manda: el espejo no lo pisa.
 *
 * **Las sesiones abiertas no dan lecturas.** Una sesión sin cerrar no tiene todavía ni WPM real ni
 * comprensión, y enseñarla con ceros sería enseñar una medida que nadie hizo. Es la misma regla que
 * `:feature:stats`, y la que hace que [isMeasuredIn] pueda leerse aquí sin repetirla.
 *
 * Un paso cuya sesión no está en [sessions] se descarta: sin su sesión no se sabe de qué perfil es, si
 * está cerrada ni quién la planificó, y adivinarlo sería inventar el contexto de una medida. Se descarta
 * también un paso que nombra un texto y **no lleva su género**, que no debería existir —lo copian el
 * plan y la migración 6 → 7— y que sin género no tiene bucket ni fila en «Por género»: el panel entero no
 * se cae por una fila así, y lo que no puede clasificar no lo enseña de ninguna manera.
 *
 * **Las lecturas en páginas no son lecturas del panel** ([ReadingMode.COMFORT], G578). No es que se
 * omitan: es que no son una medida que se haya dejado de hacer, así que contarlas entre las omitidas
 * —«fuera del análisis», «sin medir»— engordaría esos recuentos con un libro leído a gusto y diría que
 * faltó algo que nadie intentó medir. Se mira el modo del **paso**, que en una de un texto es el de la
 * sesión (su espejo): así sigue valiendo el día que un plan llevara un paso en páginas.
 */
fun dashboardReadingsOf(
    sessions: List<SessionRecord>,
    steps: List<SessionStepRecord>,
): List<DashboardReading> {
    val bySession = steps.groupBy { it.sessionId }
    return sessions
        .filter { !it.isOpen }
        .flatMap { session ->
            val own = withMirror(session, bySession[session.id].orEmpty())
            own.filter { it.isPanelReading }
                .sortedBy { it.stepIndex }
                .map { readingOf(session, it, own) }
        }
        .sortedWith(
            compareBy<DashboardReading>({ it.context.at }, { it.context.sessionId }, { it.context.stepIndex }),
        )
}

/**
 * Si el paso es una lectura del panel ([dashboardReadingsOf]): nombra un texto, empezó, lleva su género y
 * **no es una lectura en páginas** ([ReadingMode.COMFORT], G578).
 */
private val SessionStepRecord.isPanelReading: Boolean
    get() = textId != null && startedAt != null && textGenre != null && mode != ReadingMode.COMFORT

/**
 * Los pasos guardados de [session] con su espejo si le falta: el paso 0 de una sesión de un texto, que el
 * repositorio escribe en la misma transacción que la sesión y la migración a la v7 rellena, y que aquí se
 * repone **solo si no está** —por su `stepIndex`, no por si la lista está vacía—. Una sesión con plan no
 * tiene espejo, y sus pasos se devuelven tal cual.
 */
private fun withMirror(
    session: SessionRecord,
    saved: List<SessionStepRecord>,
): List<SessionStepRecord> = saved + mirrored(session).filterNot { mirror ->
    saved.any { it.stepIndex == mirror.stepIndex }
}

/** El paso 0 que una sesión de un texto debería tener guardado; una con plan no tiene espejo. */
private fun mirrored(session: SessionRecord): List<SessionStepRecord> =
    if (session.planKind == SessionPlanKind.READING) listOf(SessionStepRecord.mirrorOf(session)) else emptyList()

/**
 * Clasifica una lectura. El orden de las ramas es el que manda P1: primero lo que impide que haya
 * medida —fuera del análisis, sin comprensión—, después el suelo de ítems, y solo al final los números.
 *
 * La exclusión va **antes** que la falta de comprensión porque es la más informativa de las dos: de una
 * lectura excluida y sin medir, lo que hay que decir es que no entra en el análisis; al revés, alguien
 * leería «sin medir» y pensaría que bastaría con responder las preguntas.
 */
private fun readingOf(
    session: SessionRecord,
    step: SessionStepRecord,
    siblings: List<SessionStepRecord>,
): DashboardReading {
    val context = contextOf(session, step)
    val items = immediateItemsOf(step, siblings)
    val raw = step.comprehension
    val corrected = step.comprehensionCorrected
    // Ligada a un local como las dos de arriba: `effectiveWpm` es de `:core:model`, y una propiedad
    // pública de otro módulo no admite smart cast aunque el `when` ya haya descartado el nulo.
    val effective = step.effectiveWpm
    return when {
        step.excludedFromAnalysis -> omitted(context, ReadingOmission.EXCLUDED_FROM_ANALYSIS)
        raw == null || corrected == null -> omitted(context, ReadingOmission.NOT_MEASURED)
        items != null && !StepQuestionSplit.measuresAlone(items) ->
            DashboardReading.Counted(context, correctItems = correctItemsOf(raw, items), scoredItems = items)

        effective == null -> omitted(context, ReadingOmission.NO_EFFECTIVE_SPEED)
        else -> DashboardReading.Measured(
            context = context,
            comprehensionRaw = raw,
            comprehensionCorrected = corrected,
            effectiveWpm = effective,
            scoredItems = items,
        )
    }
}

private fun omitted(
    context: ReadingContext,
    why: ReadingOmission,
) = DashboardReading.Omitted(context, why)

/**
 * Los aciertos de una lectura del par, reconstruidos de su comprensión bruta y sus ítems.
 *
 * Se redondea porque la bruta está **ponderada por tipo** (docs/06 §6) y con pesos distintos un «2 de 3»
 * no es exactamente 2/3. Es el recuento que se enseña, no una medida: la medida de esos tres ítems no
 * existe por sí sola (G51), que es justo por lo que esta lectura es un [DashboardReading.Counted]. Quien
 * necesite los aciertos exactos los cuenta de `answer` ([ObserveTextReadings] lo hace para la ficha);
 * aquí se evita una consulta por lectura sobre meses de historial.
 */
private fun correctItemsOf(
    comprehensionRaw: Double,
    items: Int,
): Int = (comprehensionRaw * items).roundToInt().coerceIn(0, items)

/**
 * Los ítems que puntuaron en las preguntas **inmediatas** de [reading]: el `questionCount` de su paso de
 * preguntas hecho, que `PrepareStepQuestions` deja en los que puntúan de verdad, la trampa fuera. null si
 * no lo hay —una lectura sin preguntas, o el paso 0 de una lectura de un texto—, y entonces el recuento
 * no se inventa. Es la misma regla que las estadísticas de docs/07 §8.
 */
private fun immediateItemsOf(
    reading: SessionStepRecord,
    siblings: List<SessionStepRecord>,
): Int? = siblings.firstOrNull {
    it.kind == BlockKind.TEST &&
        it.aboutStepIndex == reading.stepIndex &&
        it.delayBucket == DelayBucket.IMMEDIATE &&
        it.status == StepStatus.DONE
}?.questionCount

private fun contextOf(
    session: SessionRecord,
    step: SessionStepRecord,
): ReadingContext {
    val bucket = step.bucketIn(session)
    val axis = bucket?.let { step.observedWpm(it.modeFamily) }?.takeIf { it > 0.0 }
    return ReadingContext(
        sessionId = step.sessionId,
        stepIndex = step.stepIndex,
        at = step.completedAt ?: requireNotNull(step.startedAt) { "una lectura empezó: ${step.sessionId}" },
        mode = step.mode,
        inColumns = step.readsInColumns,
        genre = requireNotNull(step.textGenre) { "una lectura lleva el género de su texto: ${step.sessionId}" },
        bucket = bucket,
        textId = requireNotNull(step.textId) { "una lectura nombra su texto: ${step.sessionId}" },
        segmentDifficulty = step.segmentDifficultyScore,
        difficultyFormulaId = step.difficultyFormulaId,
        planKind = session.planKind,
        plannedBy = session.plannedBy,
        role = SessionRole.of(step.role),
        requestedWpm = step.targetWpm ?: step.nominalWpm.takeIf { it > 0 },
        axisWpm = axis,
        achievedWpm = step.achievedWpm,
        backtrackCount = step.backtrackCount,
        wordsPresented = step.wordsPresented,
        activeMillis = step.activeMillis,
        optionCount = step.config.optionCount,
        scoreFormulaId = step.scoreFormulaId,
    )
}
