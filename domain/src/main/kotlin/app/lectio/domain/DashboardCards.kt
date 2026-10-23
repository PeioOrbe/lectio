package app.lectio.domain

import app.lectio.core.model.AdaptiveBucket
import app.lectio.core.model.AdaptiveStateRecord
import app.lectio.core.model.DrillResultRecord
import app.lectio.core.model.DrillType
import app.lectio.core.model.FatigueReportRecord
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.UserProfileRecord
import app.lectio.core.model.coherent
import app.lectio.engine.adaptive.AdaptiveConfig
import app.lectio.engine.adaptive.PsychometricFit
import app.lectio.engine.drills.DrillConfig
import app.lectio.engine.drills.staircase.Censoring
import java.time.Instant
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/*
 * Las tarjetas de docs/07 §8.2, una por una, y **solo la capa de debajo**: qué sale de qué tablas, qué
 * devuelve cada una y —lo que más importa— **qué devuelve cuando no hay datos suficientes**, que no es un
 * 0 sino «sin medir» o «aún no hay datos suficientes» (docs/07 §8.3).
 *
 * Tres reglas atraviesan el fichero entero y no se repiten en cada tarjeta:
 *
 * - **Ninguna tarjeta enseña un WPM de resultado sin su comprensión** (docs/07 §8.3). Se cumple por
 *   construcción: los números de una lectura solo se alcanzan dentro de [DashboardReading.Measured], que
 *   no se puede construir sin comprensión, y los WPM que sí pueden ir solos son controles —el pedido, el
 *   objetivo (docs/10 §179a)— y llevan ese nombre.
 * - **Las medias dejan fuera las lecturas excluidas del análisis** (G57), **los sondeos**
 *   (`ReadingContext.isProbe`: leen por encima del techo a propósito y no describen el punto de operación,
 *   docs/04 §6.5) y **separan por modo** (G90), con «texto en dos columnas» como fila propia
 *   (`ReadingContext.inColumns`). Las dispersiones —fatiga, retrocesos— **sí dibujan los sondeos**: no son
 *   medias, la pregunta que contestan es cómo se mueve una cosa con la velocidad, y ahí una lectura rápida a
 *   propósito es un punto legítimo; quien pinte puede marcarlos, porque cada punto lleva su lectura y su
 *   lectura su papel.
 * - **Ninguna media y ninguna serie de velocidad efectiva mezcla dos fórmulas** ([SameScoreFormula]):
 *   `chance_corrected_v1` y `thresholded_v1` son las dos elegibles en Ajustes (docs/10 §122d) y dan números
 *   distintos del mismo par de velocidad y comprensión (docs/04 §7.2). Lo que no comparte fórmula se cuenta y
 *   se dice; no se recalcula con la de hoy, que cambiaría el número de una lectura antigua sin avisar.
 * - **Una celda o una barra sin datos se deja vacía y se dice**: un `null` con su motivo al lado, nunca un
 *   0. Un 0 en «velocidad sostenible por género» se leería como «sostiene 0 WPM en jurídico».
 *
 * Están repartidas en varios casos de uso y no en uno solo porque cada grupo lee tablas distintas: así la
 * pantalla del grupo 3 puede recoger cada tarjeta en su propio `stateIn` y una escritura de un ejercicio
 * no vuelve a agregar meses de sesiones.
 */

// --- Velocidad sostenible (docs/07 §8.2, primera fila) -----------------------------------------------

/**
 * El «±» de una velocidad sostenible guardada (docs/07 §7.4), **sellado y no un entero**: «± 0» y «no se
 * sabe» son cosas distintas y un `Int` las escribe igual. Es lo mismo que [SustainableSpeed.At.hasErrorBand]
 * resuelve en el gráfico, aquí hecho con el tipo y no con un KDoc que haya que leer: quien reciba [Unknown]
 * no tiene ningún número con el que dibujar una banda, así que no puede dibujar una de ancho cero por
 * descuido, que es lo que P1 prohíbe (docs/00: lo que no se midió no se enseña como un 0).
 */
sealed interface SustainableBand {
    /** El ± que calculó aquel ajuste, en WPM. Positivo: una banda de ancho cero no es una banda. */
    data class Of(val plusMinusWpm: Int) : SustainableBand {
        init {
            require(plusMinusWpm > 0) { "una banda es de ancho positivo: $plusMinusWpm" }
        }
    }

    /**
     * El ajuste no dejó banda. Son tres caminos al mismo sitio, y ninguno es un ±0:
     * - la fila no la guardó (`adaptive_update.sustainableWpmError` es nullable);
     * - el ajuste no traía covarianza —una curva reconstruida desde el estado guardado, o una matriz casi
     *   singular— y el motor devolvió su tope, [PsychometricFit.MAX_ERROR], que significa «no se sabe» y
     *   no «± 2000» (su KDoc lo dice: «nunca ±0», y el tope tampoco es una banda);
     * - salió 0, que en el motor es «no hay velocidad sostenible de la que dar el error».
     */
    data object Unknown : SustainableBand

    companion object {
        /** [PsychometricFit.MAX_ERROR] redondeado, que es lo que llega guardado cuando no se sabe. */
        val UNKNOWN_WPM: Int = PsychometricFit.MAX_ERROR.roundToInt()

        /** El ± que guardó un ajuste o un estado, leído como lo que es. */
        fun of(errorWpm: Int?): SustainableBand =
            if (errorWpm != null && errorWpm > 0 && errorWpm < UNKNOWN_WPM) Of(errorWpm) else Unknown
    }
}

/**
 * El objetivo de comprensión que acompaña a una velocidad sostenible **guardada**, y de cuándo es.
 *
 * Es un tipo propio y no un [ComprehensionTarget] a secas porque el nombre es el aviso: la cifra que va al
 * lado se calculó con **el objetivo que hubiera entonces**, y este es el de hoy. Si el lector cambia el
 * objetivo en Ajustes, la pareja deja de ser coherente, y hay que decirlo en vez de que se lea como «esta
 * sostenible es la de este objetivo».
 *
 * **Por qué no se recupera el de entonces.** Ni `adaptive_state` ni `adaptive_update` guardan el objetivo
 * de cada ajuste (docs/03 §2.7), y no se puede deducir: el que usó el controlador es el del **primer paso
 * que observó en el bucket** (`AdaptiveSteps`, docs/04 §6.6), y ni el estado ni la fila del ajuste nombran
 * ese paso —la fila nombra su sesión, y la sesión no es quien congela el objetivo del bucket—. Sacarlo de
 * la sesión daría el mismo número mientras nada congelado cambie a mitad de sesión, que es una coincidencia
 * de hoy y no un contrato. Guardarlo sería un cambio de esquema que nadie ha decidido, así que se enseña el
 * de hoy y se dice.
 *
 * @property mayDifferFromEstimates **siempre true**: campo y no constante para que la pantalla tenga que
 *   leerlo, como [TransferCard.requiresSingleUserNote]. No es «el objetivo cambió», que no se sabe:
 *   `UserSettings` guarda el de ahora y ningún historial, así que no hay manera de afirmar que no cambió.
 */
data class TargetOfToday(
    val target: ComprehensionTarget,
    val mayDifferFromEstimates: Boolean = true,
)

/**
 * Sobre cuántas observaciones va un número que sale del estado guardado del adaptativo, que **no es un solo
 * recuento**.
 *
 * El estado lleva el acumulado del bucket ([inBucket]) y sube sin tope (`AdaptiveController`:
 * `observationCount + observations.size`), mientras la sostenible y su ± salen de la curva ajustada sobre la
 * **ventana** de las últimas [window] observaciones (docs/04 §6.2, [AdaptiveConfig.window]). Con 120
 * observaciones en un bucket, un «120» al lado de un número ajustado con 40 dice que el dato se apoya en
 * tres veces más lecturas de las que lo sostienen.
 *
 * **El recuento que va junto al número es [atMostInFit]**; [inBucket] solo donde se hable del bucket y no de
 * la cifra. «Como mucho» y no «exactamente» porque el recuento de la ventana no se guarda (docs/03 §2.7):
 * con el historial que el dominio le pasa al controlador sale `min(acumulado, ventana)`, y afirmarlo como
 * exacto sería fiarse de esa coincidencia.
 */
data class FitObservations(
    val inBucket: Int,
    val window: Int,
) {
    init {
        require(inBucket >= 0) { "el recuento del bucket no es negativo: $inBucket" }
        require(window > 0) { "la ventana del ajuste es positiva: $window" }
    }

    /** Las que pudieron entrar en el ajuste: la ventana es el tope. */
    val atMostInFit: Int = min(inBucket, window)

    /** El bucket tiene más de las que caben en la ventana, así que los dos recuentos no coinciden. */
    val isWindowed: Boolean get() = inBucket > window
}

/**
 * Un punto de la serie de la velocidad sostenible: lo que el controlador **decidió y guardó** en un
 * cierre (`adaptive_update`), no algo recalculado aquí.
 *
 * @property band el «±» de aquel ajuste, o que no dejó banda ([SustainableBand]).
 */
data class SustainablePoint(
    val at: Instant,
    val wpm: Int,
    val band: SustainableBand,
)

/**
 * La tarjeta de la velocidad sostenible del bucket que diga el selector de §8.1.
 *
 * **No es un WPM de resultado**: es la abscisa donde la curva del bucket cruza el objetivo de comprensión
 * (docs/04 §6.2), así que lleva su comprensión en la definición. El tipo lo garantiza: los puntos solo
 * existen dentro de [Series], que **no se puede construir sin su objetivo**.
 */
sealed interface SustainableSeriesCard {
    val bucket: AdaptiveBucket

    /**
     * La serie, de la más antigua a la más reciente, con su objetivo y su tendencia.
     *
     * @property target el objetivo de **hoy** ([TargetOfToday]), en las dos escalas, con el aviso de que
     *   cada punto se calculó con el que hubiera entonces: si el objetivo cambió por el camino, la serie
     *   tiene un escalón que no es progreso.
     * @property trend la recta sobre los puntos, con el suelo de cinco de docs/07 §8.3.
     */
    data class Series(
        override val bucket: AdaptiveBucket,
        val points: List<SustainablePoint>,
        val target: TargetOfToday,
        val trend: DashboardTrend,
    ) : SustainableSeriesCard

    /**
     * Ningún cierre del bucket dejó velocidad sostenible: o no ha habido ninguno, o la curva no gobernaba
     * todavía, o el objetivo no se alcanzaba. **No es una serie de ceros** (docs/04 §6.2): no hay serie.
     */
    data class NoData(override val bucket: AdaptiveBucket) : SustainableSeriesCard
}

/**
 * La serie de la velocidad sostenible de un bucket (docs/07 §8.2), al día.
 *
 * Sale de los ajustes que dejaron un punto en ella —con observación, con la curva activa y con
 * sostenible—, que es la misma definición con la que el motor busca la meseta (docs/04 §6.5): una sesión
 * sin medir repite la anterior y aplanaría la serie, y una de objetivo inalcanzable no es un punto.
 */
class ObserveSustainableSeries(
    private val adaptive: AdaptiveRepository,
    private val settings: SettingsRepository,
) {
    operator fun invoke(bucket: AdaptiveBucket): Flow<SustainableSeriesCard> = combine(
        adaptive.observeUpdates(bucket),
        settings.preferences.map { it.coherent() },
    ) { updates, prefs ->
        val points = updates
            .asReversed()
            .filter { it.observedWpm != null && it.curveActive && it.sustainableWpm != null }
            .map {
                SustainablePoint(
                    at = it.recordedAt,
                    wpm = requireNotNull(it.sustainableWpm),
                    band = SustainableBand.of(it.sustainableWpmError),
                )
            }
        if (points.isEmpty()) {
            SustainableSeriesCard.NoData(bucket)
        } else {
            SustainableSeriesCard.Series(
                bucket = bucket,
                points = points,
                target = TargetOfToday(ComprehensionTarget.ofToday(prefs)),
                trend = DashboardTrend.of(points.map { it.wpm.toDouble() }),
            )
        }
    }
}

// --- Por género: el mapa de calor de los dieciséis buckets (docs/07 §8.2) ----------------------------

/** Por qué una celda del mapa de calor se dibuja vacía. Ninguna de las tres se rellena con un 0. */
enum class EmptyCellReason {
    /** El bucket no tiene estado: nunca cerró en él una sesión que alimente la curva. */
    NO_DATA,

    /**
     * Tiene estado y su curva **no gobierna todavía**: menos de las ocho observaciones de docs/04 §6.2 en
     * la ventana del ajuste. La sostenible que hay la sostiene el prior, no los datos, y rellenar la celda
     * con ella sería enseñar el valor por defecto como si fuera una medida.
     */
    NOT_ENOUGH_OBSERVATIONS,

    /**
     * La asíntota ajustada queda por debajo del objetivo: **ninguna velocidad lo alcanza** (docs/04 §6.2,
     * `TARGET_UNREACHABLE`). El estado guarda 0, y ese 0 es la ausencia de una velocidad.
     */
    TARGET_UNREACHABLE,
}

/**
 * Una celda del mapa de calor: la velocidad sostenible de un bucket, o por qué no hay.
 *
 * No es «género × velocidad sostenible» a secas: sin la familia de modo en el otro eje, cada celda
 * mezclaría buckets con curvas distintas (docs/10 §92b).
 */
sealed interface GenreHeatCell {
    val bucket: AdaptiveBucket

    /**
     * La celda tiene número, y lleva su objetivo al lado por lo mismo que [SustainableSeriesCard.Series]:
     * la sostenible es un WPM definido por el objetivo que cruza.
     *
     * @property band el ± del ajuste que dejó [wpm], o que no dejó banda ([SustainableBand]).
     * @property observations los dos recuentos, y cuál acompaña al número ([FitObservations]): el del
     *   ajuste es como mucho la ventana, y el del bucket puede ser mucho mayor.
     * @property target el de **hoy** ([TargetOfToday]): `adaptive_state` no guarda el objetivo con el que se
     *   calculó [wpm] (docs/03 §2.7). Mismo aviso que en la serie.
     */
    data class Filled(
        override val bucket: AdaptiveBucket,
        val wpm: Int,
        val band: SustainableBand,
        val observations: FitObservations,
        val target: TargetOfToday,
    ) : GenreHeatCell

    /**
     * Vacía. **No se rellena con la de otro bucket ni con una media global** (docs/07 §8.2): una celda
     * vacía dice «aquí no hay curva», y cualquier relleno diría «aquí se sostiene esto».
     */
    data class Empty(
        override val bucket: AdaptiveBucket,
        val why: EmptyCellReason,
    ) : GenreHeatCell
}

/**
 * El mapa de calor de los dieciséis buckets de docs/10 §92b (docs/07 §8.2), al día, en el orden de
 * [dashboardBuckets]: las dieciséis celdas están siempre, llenas o vacías, porque una rejilla a la que le
 * faltan celdas no dice que falten datos, dice que falta el bucket.
 *
 * **La sostenible sale del estado guardado**, que es la que gobierna el entrenamiento, y no de un reajuste
 * como la del gráfico de §8.1: aquí no se dibuja ninguna curva con la que tenga que ser coherente, y el
 * número que el perfil enseña es este. La puerta de las ocho observaciones se lee en `fitConfidence`, que
 * es `n / (n + 8)` con *n* el recuento de la **ventana** del ajuste (docs/04 §6.2): vale 0,5 justo cuando
 * la curva empieza a gobernar, y por eso es el campo del estado que responde a esa pregunta, y no
 * `observationCount`, que es el acumulado del bucket. Y por eso el recuento de una celda llena es
 * [FitObservations], que lleva los dos y dice cuál acompaña al número.
 *
 * [config] es la del controlador —solo se le pregunta la ventana, que no depende de los ajustes
 * (`adaptiveConfigOf` cambia `minTargetWpm` y `probesAllowed`)—, para no repetir el 40 aquí.
 */
class ObserveGenreHeatMap(
    private val adaptive: AdaptiveRepository,
    private val settings: SettingsRepository,
    private val config: AdaptiveConfig = AdaptiveConfig(),
) {
    operator fun invoke(profileId: String = SessionLifecycle.LOCAL_PROFILE): Flow<List<GenreHeatCell>> = combine(
        adaptive.observeStates(),
        settings.preferences.map { it.coherent() },
    ) { states, prefs ->
        val target = TargetOfToday(ComprehensionTarget.ofToday(prefs))
        val byBucket = states.associateBy { it.bucket }
        dashboardBuckets(profileId).map { bucket -> cellOf(bucket, byBucket[bucket], target) }
    }

    private fun cellOf(
        bucket: AdaptiveBucket,
        state: AdaptiveStateRecord?,
        target: TargetOfToday,
    ): GenreHeatCell = when {
        state == null -> GenreHeatCell.Empty(bucket, EmptyCellReason.NO_DATA)
        state.fitConfidence < CURVE_GOVERNS_CONFIDENCE ->
            GenreHeatCell.Empty(bucket, EmptyCellReason.NOT_ENOUGH_OBSERVATIONS)

        state.sustainableWpm <= 0 -> GenreHeatCell.Empty(bucket, EmptyCellReason.TARGET_UNREACHABLE)
        else -> GenreHeatCell.Filled(
            bucket = bucket,
            wpm = state.sustainableWpm,
            band = SustainableBand.of(state.sustainableWpmError),
            observations = FitObservations(inBucket = state.observationCount, window = config.window),
            target = target,
        )
    }

    private companion object {
        /** `n / (n + 8)` con n = 8: la confianza justo cuando la curva empieza a gobernar (docs/10 §87b). */
        const val CURVE_GOVERNS_CONFIDENCE = 0.5
    }
}

// --- Las tarjetas que salen de las lecturas ---------------------------------------------------------

/**
 * Las lecturas medidas que comparten **una sola fórmula de velocidad efectiva**, y las que quedan fuera por
 * no compartirla.
 *
 * Es la misma equiparación que la banda de dificultad y la familia de modo, sobre el otro eje de la medida:
 * `session_step.scoreFormulaId` distingue las dos fórmulas elegibles en Ajustes (docs/10 §122d) y **dan
 * números distintos del mismo par de velocidad y comprensión** (docs/04 §7.2). Promediar o encadenar las dos
 * hace que una media suba o una serie baje por un cambio de ajustes y no por el lector, y nada lo diría; es
 * lo que `SessionConfigSnapshot` existe para evitar, y aquí se resuelve dejando fuera lo que no comparte
 * fórmula en vez de recalcular el histórico con la de hoy (docs/03 §6).
 *
 * @property formulaId la fórmula de las lecturas de [readings] —la de más lecturas—, o null si no queda
 *   ninguna con fórmula conocida. **Nunca el centinela** de las que no la dicen.
 * @property otherFormula las que se midieron con otra fórmula conocida.
 * @property unknownFormula las que no dicen con cuál ([ReadingContext.scoreFormulaKnown]): dos de esas
 *   tampoco se comparan entre sí, porque no se sabe si están en la misma escala.
 */
data class SameScoreFormula(
    val formulaId: String?,
    val readings: List<DashboardReading.Measured>,
    val otherFormula: Int,
    val unknownFormula: Int,
) {
    companion object {
        /** Las de [measured] que comparten la fórmula más frecuente; el empate lo rompe la primera vista. */
        fun of(measured: List<DashboardReading.Measured>): SameScoreFormula {
            val (known, unknown) = measured.partition { it.context.scoreFormulaKnown }
            val chosen = known
                .groupingBy { it.context.scoreFormulaId }
                .eachCount()
                .maxByOrNull { it.value }
                ?.key
            val own = known.filter { it.context.scoreFormulaId == chosen }
            return SameScoreFormula(
                formulaId = chosen,
                readings = own,
                otherFormula = known.size - own.size,
                unknownFormula = unknown.size,
            )
        }
    }
}

/**
 * Una fila de «Comparación de modos»: **velocidad efectiva** por modo (docs/07 §8.2).
 *
 * La velocidad efectiva es `wpm × comprensión` (docs/04 §7.2) y **no existe sin comprensión medida**
 * (docs/03 §5), así que esta tarjeta no puede saltarse la regla 2 ni queriendo. Va con el aviso de §7.2
 * en la pantalla donde sale: es una métrica interna de esta app, no una medida reconocida.
 *
 * @property meanEffectiveWpm la media de las lecturas equiparadas. **null = ninguna**, y entonces la barra
 *   se deja vacía y se dice; nunca 0.
 * @property meanComprehensionRaw la comprensión media de las mismas lecturas, para que la barra no se
 *   pueda leer sin ella.
 * @property readings sobre cuántas lecturas va: «cuatro no deciden nada» (docs/07 §8.2), y por eso el
 *   recuento va en la tarjeta y no en un pie de página opcional.
 */
data class ModeRow(
    val mode: ReadingMode,
    val inColumns: Boolean,
    val meanEffectiveWpm: Double?,
    val meanComprehensionRaw: Double?,
    val readings: Int,
)

/**
 * «Comparación de modos» (docs/07 §8.2): barras de velocidad efectiva por modo, **solo con textos
 * equiparados por la dificultad congelada del trozo que leyó cada paso** (docs/03 §6).
 *
 * **Cómo se equipara, que el documento no lo dice** 🟦 (conjetura de esta app, como los demás números de
 * la fase): la dificultad congelada del trozo se reparte en bandas de [DIFFICULTY_BAND] de ancho y se
 * compara **dentro de una sola banda**, la que cubre más modos y, a igualdad, más lecturas; el empate
 * final lo rompe la banda más baja, para que dos aperturas den la misma tarjeta. Las lecturas de las
 * demás bandas se cuentan en [outsideBand] y no se promedian con las de la elegida, que es lo que
 * «equiparado» significa: comparar el modo 2 sobre divulgación fácil con el modo 1 sobre un trozo difícil
 * mide el trozo, no el modo.
 *
 * **Qué la haría falsa**: que dos trozos con dificultad 0,42 y 0,58 no se lean igual, o que dos con 0,50 y
 * 0,59 sí. Nada de eso está medido en este lector. Mover el ancho **no pierde ningún dato**: reagrupa.
 *
 * **Un sondeo no está en ninguna barra** (`ReadingContext.isProbe`, docs/04 §6.5): lee al 115 % de la
 * sostenible a propósito, así que su comprensión baja por diseño y **no describe el punto de operación**.
 * Promediado con las demás, bajaría la barra del modo que le tocó el sondeo y la comparación mediría qué
 * modo llevó sondeos. Es el mismo criterio con el que los niveles los dejan fuera (docs/04 §6.6, última
 * viñeta: «sin sondeos»). Se cuentan en [probes] y se dice, que es lo que pide docs/07 §8.3: un gráfico
 * dice lo que no dibuja.
 *
 * **El reparto es en este orden y cada lectura cae en una sola casilla**: sondeo, otra fórmula de velocidad
 * efectiva, fórmula de velocidad efectiva desconocida, sin dificultad del trozo, dificultad de fórmula
 * desconocida, dificultad de otra fórmula, fuera de la banda, dentro. Así los recuentos y las filas suman las
 * lecturas medidas, que es lo que deja a la tarjeta decir cuántas quedan fuera sin que ninguna se pierda ni
 * se cuente dos veces.
 *
 * @property band la banda elegida, `[desde, hasta)`; null si no hay ninguna lectura equiparable.
 * @property difficultyFormulaId la fórmula con la que se midió la dificultad de las lecturas comparadas.
 *   Dos fórmulas distintas no se comparan entre sí (docs/03 §2.1), así que se elige la de más lecturas y
 *   las demás se cuentan en [otherFormula].
 * @property withoutSegmentDifficulty lecturas medidas que **no congelaron la dificultad de su trozo**
 *   (null, los pasos migrados y el paso 0 de una lectura de un texto): no se pueden equiparar y no se
 *   cuelan en ninguna barra.
 * @property unknownFormula lecturas con dificultad del trozo y **sin saber con qué fórmula se midió**: el
 *   centinela `ImportProvenance.UNKNOWN` de las filas anteriores a la v3 (docs/03 §4), o un
 *   `difficultyFormulaId` nulo. Dos de esas no son equiparables entre sí —no se sabe si sus números están
 *   en la misma escala—, y agruparlas juntas las compararía como si lo fueran, que es justo lo que esta
 *   tarjeta dice evitar. Se cuentan aquí, y no se eligen nunca como [difficultyFormulaId].
 * @property probes lecturas medidas que fueron un **sondeo**, fuera de las barras y contadas aparte.
 * @property scoreFormulaId con qué fórmula se calculó la velocidad efectiva de las barras
 *   ([SameScoreFormula]); null si no queda ninguna lectura que la diga. Las medias **no mezclan fórmulas**:
 *   dos fórmulas dan números distintos del mismo par de velocidad y comprensión (docs/04 §7.2).
 * @property otherScoreFormula lecturas medidas fuera de las barras por estar medidas con **otra** fórmula de
 *   velocidad efectiva.
 * @property unknownScoreFormula lecturas medidas que **no dicen con qué fórmula** se calculó su velocidad
 *   efectiva: el centinela de una fila migrada. No se promedian con nada, por lo mismo que las de dificultad
 *   de fórmula desconocida.
 */
data class ModeComparisonCard(
    val rows: List<ModeRow> = emptyList(),
    val band: ClosedFloatingPointRange<Double>? = null,
    val difficultyFormulaId: String? = null,
    val outsideBand: Int = 0,
    val withoutSegmentDifficulty: Int = 0,
    val otherFormula: Int = 0,
    val unknownFormula: Int = 0,
    val probes: Int = 0,
    val scoreFormulaId: String? = null,
    val otherScoreFormula: Int = 0,
    val unknownScoreFormula: Int = 0,
    val leftOut: LeftOutReadings = LeftOutReadings(),
)

/**
 * Un punto de «Fatiga vs. velocidad» (docs/07 §8.2): una **lectura medida** con su fatiga declarada, su
 * WPM y su comprensión **en el punto**. Sin la comprensión la pregunta de la tarjeta —«¿a qué velocidad
 * mantengo comprensión sin disparar la fatiga?»— no se puede contestar, y el gráfico sería un WPM de
 * resultado suelto.
 *
 * @property sharedWith cuántas lecturas de la misma sesión comparten esta fatiga. La fatiga se declara
 *   **una vez por sesión** (`fatigue_report`, docs/03 §2.6) y una sesión completa tiene varias lecturas:
 *   con esto la tarjeta puede decir que cuatro puntos verticales son una sola declaración, en vez de
 *   dejar creer que son cuatro medidas independientes.
 */
data class FatiguePoint(
    val reading: DashboardReading.Measured,
    val visualFatigue: Int,
    val mentalFatigue: Int,
    val sharedWith: Int,
)

/**
 * «Fatiga vs. velocidad» (docs/07 §8.2). Las lecturas sin comprensión medida **no se dibujan y se cuentan
 * aparte**, como en las medias de §8. Los sondeos **sí se dibujan**: la tarjeta no promedia nada y la
 * pregunta que contesta —«¿a qué velocidad mantengo comprensión sin disparar la fatiga?»— es justo la que
 * una lectura rápida a propósito ayuda a contestar. Quien pinte puede marcarlos
 * (`FatiguePoint.reading.context.isProbe`).
 *
 * @property withoutReport lecturas medidas cuya sesión no declaró fatiga: la pantalla de fatiga se puede
 *   saltar, y sin fatiga el punto no tiene ordenada. No se dibujan en 0, que diría «sin fatiga».
 */
data class FatigueVsSpeedCard(
    val points: List<FatiguePoint> = emptyList(),
    val withoutReport: Int = 0,
    val leftOut: LeftOutReadings = LeftOutReadings(),
)

/**
 * Un punto de «Transferencia» (docs/07 §8.2, docs/08 §4.3): la **velocidad efectiva** de una prueba de
 * transferencia contra las sesiones de entrenamiento que había antes.
 *
 * @property trainingSessionsBefore sesiones de entrenamiento cerradas que empezaron antes de esta lectura:
 *   el eje de docs/08 §4.3, que cuenta la función `trainingSessionsBefore`. Cuentan las libres y las del
 *   programa, con una tanda de lectura de corrido como **una** aunque tenga una sesión por trozo; las
 *   pruebas de transferencia, la línea base y los experimentos no son entrenamiento y no se cuentan a sí
 *   mismos.
 * @property isBaseline la lectura es de la línea base: es el punto marcado de docs/08 §4.3, la referencia
 *   con la que se compara todo lo demás.
 */
data class TransferPoint(
    val reading: DashboardReading.Measured,
    val trainingSessionsBefore: Int,
    val isBaseline: Boolean,
)

/**
 * «Transferencia» (docs/07 §8.2): velocidad efectiva en texto convencional no entrenado, en **serie** y no
 * en barras pre/post —con seis pruebas, dos barras esconden justo lo de en medio (docs/08 §4.3)—.
 *
 * Qué lecturas entran: las de sesiones `TRANSFER_TEST` y `BASELINE` **leídas en el modo 1 a una columna**
 * (`ReadingMode.CONVENTIONAL` sin `ReadingContext.inColumns`), que es la condición de control y lo que la
 * tarjeta dice medir: «texto convencional no entrenado —modo 1, corpus curado—» (docs/07 §8.2). Por eso
 * se filtra por el modo y no solo por el origen: una ronda de transferencia lee la **prueba 1 en RSVP**
 * (docs/08 §4.1, `PlanTransferSession`), que mide la mejora dentro del formato entrenado y no la
 * transferencia a texto convencional; esa lectura no es de esta serie y sigue en las medias por modo de
 * Estadísticas. Tampoco el modo 1 en dos columnas, que es otra maquetación (docs/10 §119c, G90). Las
 * pruebas 2, 3 y 4 —el modo 1 a una columna, con texto sin reserva, del género no entrenado y difícil—
 * entran las tres en la misma serie, como las describe la fila de docs/07 §8.2; la línea base es entera
 * del modo 1 y entra marcada ([TransferPoint.isBaseline]). Que sean de corpus curado lo garantiza la
 * regla de oro (regla 8, `QuestionResolver`), y esta tarjeta no lo vuelve a comprobar.
 *
 * [leftOut] cuenta solo lo que esta serie deja fuera **de entre sus lecturas** (del modo 1 a una columna):
 * la prueba en RSVP no es una omisión de esta tarjeta, es de otra medida.
 *
 * @property requiresSingleUserNote **siempre true**: la nota de docs/08 §4.3 —un solo usuario, sin grupo
 *   de control, es una observación y no una demostración— va junto al gráfico siempre. Es un campo y no
 *   una constante para que la pantalla que lo pinte tenga que leerlo.
 * @property scoreFormulaId con qué fórmula se calculó la velocidad efectiva de [points] ([SameScoreFormula]);
 *   null si no queda ninguna prueba que la diga. **La serie no encadena dos fórmulas**: si el lector la cambia
 *   en Ajustes, dos pruebas igual de buenas valen cosas distintas y el escalón se leería como un cambio del
 *   lector, que es justo lo que esta tarjeta mide (docs/04 §7.2, docs/10 §122d).
 * @property otherScoreFormula pruebas medidas fuera de la serie por estar medidas con **otra** fórmula.
 * @property unknownScoreFormula pruebas medidas que **no dicen con qué fórmula** se midió su velocidad
 *   efectiva. No van al 0 ni se dibujan: se cuentan.
 */
data class TransferCard(
    val points: List<TransferPoint> = emptyList(),
    val scoreFormulaId: String? = null,
    val otherScoreFormula: Int = 0,
    val unknownScoreFormula: Int = 0,
    val leftOut: LeftOutReadings = LeftOutReadings(),
    val requiresSingleUserNote: Boolean = true,
)

/**
 * Un punto de «Retrocesos» (docs/07 §8.2): retrocesos por cada 100 palabras frente al WPM **pedido** —un
 * control, no un resultado (docs/10 §179a)—, con la comprensión de la lectura en el punto.
 *
 * La comprensión está aquí porque la frase que la tarjeta quiere poder decir —«si los retrocesos suben con
 * la velocidad, la velocidad es prestada»— es una frase **sobre la comprensión**: sin ella en el gráfico
 * no se puede decir.
 */
data class BacktrackPoint(
    val reading: DashboardReading.Measured,
    val requestedWpm: Int,
    val backtracksPer100Words: Double,
)

/**
 * «Retrocesos» (docs/07 §8.2). Solo de los modos que los miden ([measuresBacktracks]): el modo 1 no los
 * mide y sus marcas de relectura no son retrocesos. Los sondeos **sí se dibujan**, por lo mismo que en
 * «Fatiga vs. velocidad»: la frase que la tarjeta quiere poder decir —si los retrocesos suben con la
 * velocidad, la velocidad es prestada— se apoya precisamente en las lecturas rápidas.
 *
 * @property withoutRequestedWpm lecturas medidas de un modo que sí los mide y **sin WPM pedido**: no
 *   tienen abscisa. No van al 0, que diría «se pidió leer a cero».
 * @property modesWithoutBacktracks lecturas medidas que quedan fuera por su modo, para que la tarjeta pueda
 *   decir que la condición de control no está por no medirse y no por no tener retrocesos.
 */
data class BacktrackCard(
    val points: List<BacktrackPoint> = emptyList(),
    val withoutRequestedWpm: Int = 0,
    val modesWithoutBacktracks: Int = 0,
    val leftOut: LeftOutReadings = LeftOutReadings(),
)

/**
 * «Volumen» (docs/07 §8.2), deliberadamente la última: sesiones, tiempo entrenado y palabras procesadas,
 * de los totales del perfil (docs/03 §2.8), que los suma el cierre de cada sesión.
 *
 * **Sin racha de días** (docs/10 §127d). No es que no se calcule: es que **el tipo no tiene el campo**, así
 * que no se puede pintar una por descuido. Una racha empuja a sesiones vacías solo por mantenerla, y una
 * sesión vacía es un dato malo en la serie.
 *
 * Ningún WPM: son recuentos, no resultados. Y sellado por lo mismo que lo está el ±: **un perfil sin fila no
 * es un perfil con tres ceros**. La fila `"local"` la escribe la base al nacer o al migrar a la v6
 * (`RoomProfileRepository`), así que no tenerla no es «no ha entrenado nada», es que no se ha podido leer lo
 * que suma el cierre de cada sesión, y «0 sesiones · 0 min · 0 palabras» lo contaría como un historial
 * vacío medido.
 */
sealed interface VolumeCard {
    /** Los totales que lleva el perfil. Valen 0 recién instalado, y ese 0 sí está contado. */
    data class Totals(
        val sessions: Int,
        val activeMillis: Long,
        val words: Long,
    ) : VolumeCard

    /** No hay fila de perfil de la que leerlos: la tarjeta lo dice y no enseña ningún recuento. */
    data object NoProfile : VolumeCard
}

/** Las cuatro tarjetas que salen de las lecturas, más «Volumen». */
data class ReadingCards(
    val modes: ModeComparisonCard = ModeComparisonCard(),
    val fatigue: FatigueVsSpeedCard = FatigueVsSpeedCard(),
    val transfer: TransferCard = TransferCard(),
    val backtracks: BacktrackCard = BacktrackCard(),
    val volume: VolumeCard = VolumeCard.NoProfile,
)

/**
 * Las tarjetas que agregan lecturas (docs/07 §8.2), al día: comparación de modos, fatiga vs. velocidad,
 * transferencia, retrocesos y volumen.
 *
 * Van juntas porque leen lo mismo —las sesiones y todos sus pasos— y separarlas en cinco casos de uso
 * haría cinco veces la misma agregación de meses de historial.
 */
class ObserveReadingCards(
    private val dashboard: DashboardRepository,
    private val sessions: SessionRepository,
    private val fatigue: FatigueRepository,
    private val profiles: ProfileRepository,
) {
    operator fun invoke(profileId: String = SessionLifecycle.LOCAL_PROFILE): Flow<ReadingCards> = combine(
        sessions.observeAll(),
        dashboard.observeSteps(),
        fatigue.observeAll(),
        profiles.observe(profileId),
    ) { rows, steps, reports, profile ->
        val readings = dashboardReadingsOf(rows, steps)
        ReadingCards(
            modes = modeComparisonOf(readings),
            fatigue = fatigueVsSpeedOf(readings, reports),
            transfer = transferOf(readings, rows),
            backtracks = backtracksOf(readings),
            volume = volumeOf(profile),
        )
    }
}

// --- Comparación de modos ----------------------------------------------------------------------------

/** El ancho de una banda de dificultad congelada 🟦. La dificultad va de 0 a 1 (docs/04 §5). */
const val DIFFICULTY_BAND = 0.1

/**
 * «Comparación de modos» sobre [readings]: la media de velocidad efectiva por modo dentro de la banda de
 * dificultad que más modos cubre, **sin sondeos y sin dificultades de fórmula desconocida**. Pura, para que
 * su regla de equiparación se pueda probar sin base.
 */
fun modeComparisonOf(readings: List<DashboardReading>): ModeComparisonCard {
    val measured = readings.filterIsInstance<DashboardReading.Measured>()
    // el punto de operación es lo que la tarjeta compara: un sondeo lee por encima del techo (docs/04 §6.5)
    val (probes, atOperatingPoint) = measured.partition { it.context.isProbe }
    // y antes de equiparar los textos, la medida: dos fórmulas de velocidad efectiva no se promedian
    val score = SameScoreFormula.of(atOperatingPoint)
    val (withDifficulty, withoutDifficulty) = score.readings.partition { it.context.segmentDifficulty != null }
    val (withFormula, unknownFormula) = withDifficulty.partition { it.context.difficultyFormulaKnown }
    val formula = withFormula
        .groupingBy { requireNotNull(it.context.difficultyFormulaId) }
        .eachCount()
        .maxByOrNull { it.value }
        ?.key
    val comparable = withFormula.filter { it.context.difficultyFormulaId == formula }
    val band = bandOf(comparable)
    val inBand = comparable.filter { band != null && bandIndexOf(it) == band }
    return ModeComparisonCard(
        rows = rowsOf(inBand),
        band = band?.let { (it * DIFFICULTY_BAND).rangeTo((it + 1) * DIFFICULTY_BAND) },
        difficultyFormulaId = formula,
        outsideBand = comparable.size - inBand.size,
        withoutSegmentDifficulty = withoutDifficulty.size,
        otherFormula = withFormula.size - comparable.size,
        unknownFormula = unknownFormula.size,
        probes = probes.size,
        scoreFormulaId = score.formulaId,
        otherScoreFormula = score.otherFormula,
        unknownScoreFormula = score.unknownFormula,
        leftOut = LeftOutReadings.of(readings),
    )
}

/**
 * La banda elegida: la que cubre más filas de modo y, a igualdad, más lecturas; el empate final lo rompe la
 * banda más baja, para que la tarjeta no baile entre dos aperturas. null sin ninguna lectura equiparable.
 */
private fun bandOf(readings: List<DashboardReading.Measured>): Int? = readings
    .groupBy { bandIndexOf(it) }
    .entries
    .sortedWith(
        compareByDescending<Map.Entry<Int, List<DashboardReading.Measured>>> { entry ->
            entry.value.distinctBy { it.context.mode to it.context.inColumns }.size
        }.thenByDescending { it.value.size }.thenBy { it.key },
    )
    .firstOrNull()
    ?.key

private fun bandIndexOf(reading: DashboardReading.Measured): Int =
    floor(requireNotNull(reading.context.segmentDifficulty) / DIFFICULTY_BAND).toInt()

/**
 * Una fila por modo **y por maquetación**: «texto en dos columnas» es una barra propia, aparte de «lectura
 * convencional» (G90, el filtro `readsInColumns`). Sin el filtro, una séptima condición de lectura se
 * promediaría con la condición de control.
 *
 * Las filas salen en el orden de [ReadingMode] y las dos columnas detrás de su modo: un orden fijo para que
 * la tarjeta no reordene las barras al llegar una lectura.
 */
private fun rowsOf(readings: List<DashboardReading.Measured>): List<ModeRow> = readings
    .groupBy { it.context.mode to it.context.inColumns }
    .map { (key, group) ->
        ModeRow(
            mode = key.first,
            inColumns = key.second,
            meanEffectiveWpm = group.map { it.effectiveWpm }.average(),
            meanComprehensionRaw = group.map { it.comprehensionRaw }.average(),
            readings = group.size,
        )
    }
    .sortedWith(compareBy<ModeRow>({ it.mode.ordinal }, { it.inColumns }))

// --- Fatiga vs. velocidad ----------------------------------------------------------------------------

/** «Fatiga vs. velocidad» sobre [readings] y los informes de fatiga de sus sesiones. */
fun fatigueVsSpeedOf(
    readings: List<DashboardReading>,
    reports: List<FatigueReportRecord>,
): FatigueVsSpeedCard {
    val measured = readings.filterIsInstance<DashboardReading.Measured>()
    val bySession = reports.associateBy { it.sessionId }
    val perSession = measured.groupingBy { it.context.sessionId }.eachCount()
    val points = measured.mapNotNull { reading ->
        bySession[reading.context.sessionId]?.let { report ->
            FatiguePoint(
                reading = reading,
                visualFatigue = report.visualFatigue,
                mentalFatigue = report.mentalFatigue,
                sharedWith = perSession.getValue(reading.context.sessionId),
            )
        }
    }
    return FatigueVsSpeedCard(
        points = points,
        withoutReport = measured.size - points.size,
        leftOut = LeftOutReadings.of(readings),
    )
}

// --- Transferencia -----------------------------------------------------------------------------------

/** Las sesiones cuyas lecturas son puntos de la tarjeta de transferencia. */
private val TRANSFER_ORIGINS = setOf(SessionOrigin.TRANSFER_TEST, SessionOrigin.BASELINE)

/**
 * «Transferencia» sobre [readings], con [sessions] para contar el entrenamiento anterior a cada prueba.
 *
 * Ese recuento es [trainingSessionsBefore], el mismo con el que el calendario coloca las pruebas hechas
 * (`TransferSchedule.doneIn`), y no una copia: el eje de este gráfico y el reloj de las pruebas son la
 * misma cuenta (docs/08 §4.1 y §4.3), y una tanda de lectura de corrido vale **una** sesión en los dos.
 */
fun transferOf(
    readings: List<DashboardReading>,
    sessions: List<SessionRecord>,
): TransferCard {
    // la condición de control a una columna: la prueba 1 en RSVP y el modo 1 en columnas no son esta serie
    val own = readings.filter {
        it.context.plannedBy in TRANSFER_ORIGINS &&
            it.context.mode == ReadingMode.CONVENTIONAL &&
            !it.context.inColumns
    }
    // una serie no encadena dos fórmulas de velocidad efectiva: el escalón no sería del lector
    val score = SameScoreFormula.of(own.filterIsInstance<DashboardReading.Measured>())
    val points = score.readings.map { reading ->
        TransferPoint(
            reading = reading,
            trainingSessionsBefore = trainingSessionsBefore(sessions, reading.context.at),
            isBaseline = reading.context.plannedBy == SessionOrigin.BASELINE,
        )
    }
    return TransferCard(
        points = points,
        scoreFormulaId = score.formulaId,
        otherScoreFormula = score.otherFormula,
        unknownScoreFormula = score.unknownFormula,
        leftOut = LeftOutReadings.of(own),
    )
}

// --- Retrocesos --------------------------------------------------------------------------------------

/** «Retrocesos» sobre [readings] (docs/07 §8.2). */
fun backtracksOf(readings: List<DashboardReading>): BacktrackCard {
    val measured = readings.filterIsInstance<DashboardReading.Measured>()
    val measuring = measured.filter { it.context.mode.measuresBacktracks }
    val points = measuring.mapNotNull { reading ->
        val requested = reading.context.requestedWpm
        val rate = reading.context.backtracksPer100Words
        if (requested == null || rate == null) {
            null
        } else {
            BacktrackPoint(reading = reading, requestedWpm = requested, backtracksPer100Words = rate)
        }
    }
    return BacktrackCard(
        points = points,
        withoutRequestedWpm = measuring.size - points.size,
        modesWithoutBacktracks = measured.size - measuring.size,
        leftOut = LeftOutReadings.of(readings),
    )
}

// --- Volumen -----------------------------------------------------------------------------------------

/** «Volumen» (docs/07 §8.2) de los totales del perfil, o [VolumeCard.NoProfile] si no tiene fila. */
fun volumeOf(profile: UserProfileRecord?): VolumeCard = if (profile == null) {
    VolumeCard.NoProfile
} else {
    VolumeCard.Totals(
        sessions = profile.totalSessions,
        activeMillis = profile.totalActiveMillis,
        words = profile.totalWordsProcessed,
    )
}

// --- Ejercicios (docs/07 §8.2, última fila antes de Volumen) ----------------------------------------

/**
 * Un umbral de un ejercicio en el eje de tiempo (docs/03 §2.8).
 *
 * @property unit las unidades del umbral (`drill_result.thresholdUnit`): milisegundos, grados o elementos
 *   según el ejercicio. **Nunca WPM**: las columnas se miden en ms por salto.
 * @property isLimit el umbral quedó contra un extremo de la rejilla, así que **no es una medida** (docs/01
 *   §2.13): [value] es el extremo, no el umbral, y se dibuja como límite («≥ tope», «≤ suelo»).
 * @property atHardEnd el extremo que tocó es el difícil, es decir, el nivel se quedó corto.
 */
data class DrillThresholdPoint(
    val at: Instant,
    val value: Double,
    val unit: String,
    val isLimit: Boolean,
    val atHardEnd: Boolean,
)

/** Un punto de la otra serie: la **velocidad efectiva** de una lectura, que lleva su comprensión dentro. */
data class EffectiveSpeedPoint(
    val at: Instant,
    val effectiveWpm: Double,
    val comprehensionRaw: Double,
)

/**
 * Lo que la tarjeta de un ejercicio **no dibuja**, con el motivo de cada pasada que deja fuera. Es lo mismo
 * que [LeftOutReadings] hace con las lecturas, y era la única tarjeta del panel que no lo tenía: enseñaba
 * «12 pasadas» y ni un umbral sin decir por qué, que es el silencio que docs/07 §8.3 prohíbe. Con el ahorro
 * de batería activo, por ejemplo, el periodo de fotograma medido no es el declarado y ninguna pasada cuenta
 * ([timingNotValid]), y sin este recuento la tarjeta salía vacía sin explicación.
 *
 * Cada pasada cae en **una** casilla y solo en una, así que `pasadas = umbrales + total`
 * ([DrillCard.passes], [DrillCard.thresholds]) y los recuentos se pueden sumar y restar sin contar dos
 * veces.
 *
 * @property timingNotValid el periodo de fotograma medido no era el declarado (`drill_result.timingValid`):
 *   sus exposiciones no fueron las pedidas, así que la pasada no cuenta para la regla de niveles ni para la
 *   serie (`PassOutcome.counts`).
 * @property stoppedByFlagged la pasada se paró por ensayos marcados: el display no presentaba lo pedido.
 * @property otherLevel cuenta, y es de **otro nivel** que la última que cuenta: los umbrales de niveles
 *   distintos miden tareas distintas y no van en la misma serie (docs/04 §8.1).
 * @property otherEyeDistance cuenta y es del mismo nivel, y su umbral son **grados medidos con otro método
 *   de distancia** (docs/04 §8): tampoco se comparan.
 * @property otherStimuli cuenta, es del mismo nivel y del mismo método, y se hizo con **otros estímulos**
 *   (`DrillProgress.sameStimuli`): una versión de los generadores cambió entre las dos lo que ese ejercicio
 *   enseña o pregunta —la 2 hizo parecidas las falsas de cuatro ejercicios y de «¿cuál no salió?»—, así que
 *   su umbral es de otra tarea y no va en la serie (docs/04 §8.1).
 * @property withoutThreshold entra en la serie y **no dejó umbral**: pocas reversiones
 *   (`drill_result.thresholdEstimate` nulo). No es un 0 ni un extremo de la rejilla: es «sin medir».
 * @property unreadableUnit entra en la serie y su umbral está en **unidades de otra versión** del motor, así
 *   que no se sabe leer y no se pinta con un valor cualquiera.
 */
data class LeftOutPasses(
    val timingNotValid: Int = 0,
    val stoppedByFlagged: Int = 0,
    val otherLevel: Int = 0,
    val otherEyeDistance: Int = 0,
    val otherStimuli: Int = 0,
    val withoutThreshold: Int = 0,
    val unreadableUnit: Int = 0,
) {
    val total: Int
        get() = timingNotValid + stoppedByFlagged + otherLevel + otherEyeDistance + otherStimuli +
            withoutThreshold + unreadableUnit

    val isEmpty: Boolean get() = total == 0

    companion object {
        /**
         * Lo que [history] —las pasadas de **un** ejercicio— deja fuera de la serie de [reference], su última
         * pasada que cuenta, cuyo nivel, método de distancia y estímulos fijan la serie. Sin ninguna que
         * cuente, [reference] es null y todas caen en los dos primeros motivos, que es justo lo que significa.
         */
        fun of(
            history: List<DrillResultRecord>,
            reference: DrillResultRecord?,
        ): LeftOutPasses {
            val config = reference?.let(DrillProgress::configOf)
            val why = history.mapNotNull { whyLeftOut(it, reference, config) }
            return LeftOutPasses(
                timingNotValid = why.count { it == PassOmission.TIMING_NOT_VALID },
                stoppedByFlagged = why.count { it == PassOmission.STOPPED_BY_FLAGGED },
                otherLevel = why.count { it == PassOmission.OTHER_LEVEL },
                otherEyeDistance = why.count { it == PassOmission.OTHER_EYE_DISTANCE },
                otherStimuli = why.count { it == PassOmission.OTHER_STIMULI },
                withoutThreshold = why.count { it == PassOmission.WITHOUT_THRESHOLD },
                unreadableUnit = why.count { it == PassOmission.UNREADABLE_UNIT },
            )
        }

        /**
         * Por qué esta pasada no está en la serie de umbrales, o null si sí está. Las ramas van en el orden
         * en que se aplican los filtros (`DrillProgress.series` y después el umbral), y son **excluyentes**:
         * lo que no midió lo pedido no se cuenta además como «de otro nivel», que sería contar la misma
         * pasada dos veces.
         */
        private fun whyLeftOut(
            record: DrillResultRecord,
            reference: DrillResultRecord?,
            referenceConfig: DrillConfig?,
        ): PassOmission? {
            val outcome = DrillProgress.outcomeOf(record)
            val threshold = DrillProgress.thresholdOf(record)
            return when {
                !outcome.timingValid -> PassOmission.TIMING_NOT_VALID
                outcome.tooManyFlagged -> PassOmission.STOPPED_BY_FLAGGED
                reference == null || record.level != reference.level -> PassOmission.OTHER_LEVEL
                !DrillProgress.sameDistanceMethod(record, reference) -> PassOmission.OTHER_EYE_DISTANCE
                !DrillProgress.sameStimuli(record, reference, referenceConfig) -> PassOmission.OTHER_STIMULI
                threshold == null -> PassOmission.UNREADABLE_UNIT
                threshold.value == null -> PassOmission.WITHOUT_THRESHOLD
                else -> null
            }
        }
    }
}

/** Las casillas de [LeftOutPasses], una por pasada: el orden de `whyLeftOut` decide cuál le toca. */
private enum class PassOmission {
    TIMING_NOT_VALID,
    STOPPED_BY_FLAGGED,
    OTHER_LEVEL,
    OTHER_EYE_DISTANCE,
    OTHER_STIMULI,
    WITHOUT_THRESHOLD,
    UNREADABLE_UNIT,
}

/**
 * La tarjeta «Ejercicios» de un ejercicio (docs/07 §8.2): **dos series sobre el mismo eje de tiempo y
 * ningún coeficiente**.
 *
 * No hay campo de correlación ni de valor p, y no es un olvido: con el suelo de cinco puntos de docs/07
 * §8.3 un coeficiente sería ruido con tres decimales, y docs/10 §131 recomienda no mostrar un valor p con
 * N = 1. La tarjeta **no afirma que una serie explique la otra**: enseña si se mueven juntas y deja la
 * conclusión al usuario.
 *
 * @property level el nivel de la última pasada que cuenta: los umbrales de niveles distintos miden tareas
 *   distintas y no van en la misma serie (docs/04 §8.1).
 * @property passes **todas** sus pasadas guardadas, libres y de sesión, cuenten o no, como en el apartado
 *   «Ejercicios» de las estadísticas. Por sí solo no dice nada de [thresholds]: lo que falta entre los dos
 *   números está en [leftOut], con su motivo.
 * @property leftOut de esas pasadas, las que **no** están en [thresholds] y por qué. Sin esto, doce pasadas
 *   con el ahorro de batería activo se enseñaban como «12 pasadas» y ningún umbral, sin decir que ninguna
 *   midió lo pedido (docs/07 §8.3).
 * @property passesWithPowerSave de [passes], cuántas se midieron con el **ahorro de batería activo**
 *   (docs/10 §106d). **No es una casilla de [leftOut]**, y eso es lo que hay que decir: `DrillProgress.series`
 *   no filtra por eso, así que una pasada así con el periodo de fotograma declarado **está dibujada**, aunque
 *   el paso de una sesión sí queda fuera del análisis por ello (`RecordDrillRun`). La práctica libre no tiene
 *   paso del que sacarlo y por eso el dato está en la fila de la pasada.
 * @property thresholds sus umbrales comparables, en orden (`DrillProgress.series`).
 * @property reading la velocidad efectiva de las lecturas medidas **del mismo periodo** —entre la primera y
 *   la última pasada de la serie— y **de una sola fórmula** ([SameScoreFormula]), que es la medida de lectura
 *   que lleva su comprensión dentro y por eso puede ir aquí sin saltarse la regla 2.
 * @property scoreFormulaId con qué fórmula se calculó la velocidad efectiva de [reading]; null cuando no hay
 *   ninguna lectura dibujada. El `init` no admite una serie dibujada sin nombrar su fórmula: la forma de la
 *   segunda serie cambiaría por un ajuste y no por el lector.
 * @property otherScoreFormula lecturas del periodo medidas con **otra** fórmula de velocidad efectiva.
 * @property unknownScoreFormula lecturas del periodo que **no dicen con qué fórmula** se midió la suya.
 * @property trend la recta sobre los umbrales que **son una medida**: un límite censurado no lo es. Con
 *   menos de cinco, «aún no hay datos suficientes para una tendencia».
 * @property requiresTransferWarning **siempre true**: el aviso de docs/01 §2.6 —lo habitual es mejorar en
 *   la tarea entrenada y no en otras— va con la tarjeta. Campo y no constante para que haya que leerlo.
 *
 * Ni [leftOut] ni [passesWithPowerSave] tienen valor por defecto, y el `init` comprueba que los recuentos
 * cuadren: un 0 por descuido diría que la tarjeta no deja nada fuera, que es la afirmación que este arreglo
 * existe para no volver a hacer.
 */
data class DrillCard(
    val type: DrillType,
    val level: Int,
    val passes: Int,
    val thresholds: List<DrillThresholdPoint>,
    val reading: List<EffectiveSpeedPoint>,
    val trend: DashboardTrend,
    val leftOut: LeftOutPasses,
    val passesWithPowerSave: Int,
    val scoreFormulaId: String? = null,
    val otherScoreFormula: Int = 0,
    val unknownScoreFormula: Int = 0,
    val requiresTransferWarning: Boolean = true,
) {
    init {
        require(passes == thresholds.size + leftOut.total) {
            "$passes pasadas de ${type.name}: ${thresholds.size} dibujadas y ${leftOut.total} fuera no suman"
        }
        require(passesWithPowerSave in 0..passes) { "$passesWithPowerSave con ahorro de batería de $passes" }
        require(reading.isEmpty() || scoreFormulaId != null) {
            "${reading.size} lecturas dibujadas de ${type.name} sin decir con qué fórmula se midieron"
        }
    }
}

/**
 * La tarjeta «Ejercicios» de cada ejercicio con alguna pasada (docs/07 §8.2), al día.
 *
 * Lee los ocho historiales y las lecturas: la segunda serie es de lectura, así que hace falta el mismo
 * cruce de sesiones y pasos que las demás tarjetas.
 */
class ObserveDrillCards(
    private val dashboard: DashboardRepository,
    private val sessions: SessionRepository,
    private val drills: DrillRepository,
) {
    operator fun invoke(): Flow<List<DrillCard>> = combine(
        sessions.observeAll(),
        dashboard.observeSteps(),
        histories(),
    ) { rows, steps, byType ->
        val readings = dashboardReadingsOf(rows, steps).filterIsInstance<DashboardReading.Measured>()
        DrillType.entries.mapNotNull { type -> cardOrNull(type, byType[type].orEmpty(), readings) }
    }

    /** null si el ejercicio no tiene ninguna pasada: entonces no hay tarjeta que enseñar, ni una vacía. */
    private fun cardOrNull(
        type: DrillType,
        history: List<DrillResultRecord>,
        readings: List<DashboardReading.Measured>,
    ): DrillCard? = if (history.isEmpty()) null else drillCardOf(type, history, readings)

    private fun histories(): Flow<Map<DrillType, List<DrillResultRecord>>> =
        combine(DrillType.entries.map { type -> drills.observeHistory(type).map { type to it } }) { it.toMap() }
}

/**
 * La tarjeta de un ejercicio con [history] en orden cronológico y las lecturas medidas del historial.
 *
 * El nivel y la serie comparable los decide el motor, no esta función: `DrillProgress.series` deja las
 * pasadas del mismo nivel, con el mismo método de distancia si el umbral son grados, hechas con los mismos
 * estímulos, y solo las que cuentan. Un umbral que no se puede leer —una unidad de otra versión— no entra en
 * la serie en vez de entrar con un valor cualquiera.
 */
fun drillCardOf(
    type: DrillType,
    history: List<DrillResultRecord>,
    readings: List<DashboardReading.Measured>,
): DrillCard {
    // Solo las de este ejercicio, como en el apartado de las estadísticas: así lo que la tarjeta cuenta
    // ([DrillCard.passes]) y lo que deja fuera con su motivo describen las mismas pasadas.
    val own = history.filter { it.drillType == type }
    val last = own.lastOrNull { DrillProgress.outcomeOf(it).counts }
    val series = last?.let { DrillProgress.series(own, it) }.orEmpty()
    val thresholds = series.mapNotNull { thresholdPointOf(it) }
    val from = thresholds.firstOrNull()?.at
    val to = thresholds.lastOrNull()?.at
    // el periodo de la serie de umbrales; sin umbrales no hay periodo y la otra serie se queda vacía
    val period = if (from != null && to != null) from..to else null
    // y de ese periodo, una sola fórmula de velocidad efectiva: dos juntas dan una forma que no es del lector
    val score = SameScoreFormula.of(readings.filter { period != null && it.context.at in period })
    return DrillCard(
        type = type,
        // sin ninguna pasada de este ejercicio, el nivel de partida, que es el que da `DrillProgress.verdict`
        level = last?.level ?: own.maxOfOrNull { it.level } ?: 1,
        passes = own.size,
        thresholds = thresholds,
        reading = score.readings.map { EffectiveSpeedPoint(it.context.at, it.effectiveWpm, it.comprehensionRaw) },
        trend = DashboardTrend.of(thresholds.filterNot { it.isLimit }.map { it.value }),
        leftOut = LeftOutPasses.of(own, last),
        passesWithPowerSave = own.count { it.powerSaveActive },
        scoreFormulaId = score.formulaId,
        otherScoreFormula = score.otherFormula,
        unknownScoreFormula = score.unknownFormula,
    )
}

/**
 * El umbral de una pasada como punto del eje de tiempo; null si **no hay umbral** —pocas reversiones
 * (`drill_result.thresholdEstimate` nulo)— o si su unidad no es de esta versión del motor. En los dos casos
 * no se dibuja nada: un umbral que no se sabe leer no se pinta con un valor cualquiera.
 */
private fun thresholdPointOf(record: DrillResultRecord): DrillThresholdPoint? {
    val threshold = DrillProgress.thresholdOf(record)
    val value = threshold?.value
    return if (threshold != null && value != null) {
        DrillThresholdPoint(
            at = record.completedAt,
            value = value,
            unit = threshold.unit.name,
            isLimit = threshold.censoring != Censoring.NONE,
            atHardEnd = threshold.censoredAtHardEnd,
        )
    } else {
        null
    }
}
