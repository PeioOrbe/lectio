package app.lectio.domain

import app.lectio.core.model.AdaptiveBucket
import app.lectio.core.model.AdaptiveStateRecord
import app.lectio.core.model.AdaptiveUpdateRecord
import app.lectio.core.model.GenreFamily
import app.lectio.core.model.ModeFamily
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.coherent
import app.lectio.engine.adaptive.AdaptiveConfig
import app.lectio.engine.adaptive.CurveParams
import app.lectio.engine.adaptive.Observation
import app.lectio.engine.adaptive.PsychometricFit
import app.lectio.engine.metrics.corrected
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/*
 * El gráfico principal del panel: WPM × comprensión con **selector de bucket** (docs/07 §8.1, G308).
 *
 * Las tres cosas que este fichero tiene que hacer bien, y que son justo donde se falla:
 *
 * 1. **La curva es por bucket** (docs/10 §92b). Un ajuste sobre familias de modo mezcladas no describe
 *    ninguna, y la velocidad sostenible —que se define como el WPM en el que la curva **de un bucket**
 *    cruza el objetivo— no sería de nada en concreto. El selector elige qué se **ajusta**; el símbolo de
 *    cada punto sigue diciendo qué modo lo produjo, que es lo que §92b pide y lo que permite ver el par
 *    con y sin ORP en el mismo gráfico.
 * 2. **La curva se reajusta, no se lee.** `adaptive_update` guarda `sustainableWpm` y su error, **no**
 *    `w50` ni `slope` (docs/03 §2.7), así que la curva de hace N observaciones hay que volver a
 *    ajustarla desde las observaciones guardadas. Leer el campo y llamarlo «la curva de entonces» sería
 *    enseñar otra cosa.
 * 3. **La nube y la curva no tienen el mismo número de elementos, y se dice.** La nube son **lecturas**
 *    y la curva se ajusta sobre **observaciones**: el par de los pasos 4 y 5 son dos puntos y una sola
 *    observación (docs/04 §6.6), y una lectura de antes de que existiera el adaptativo dejó punto y no
 *    dejó fila en `adaptive_update`. Por eso [ComprehensionChart] lleva los dos recuentos.
 */

/**
 * Los dieciséis buckets de docs/10 §92b para un perfil, **en su orden**: familia de modo × familia de
 * género, tal como declaran los dos enums.
 *
 * El orden es parte del contrato y no una casualidad: es lo que rompe el empate cuando el selector abre
 * «el bucket con más observaciones» (G308), y por eso dos aperturas seguidas enseñan el mismo gráfico.
 */
fun dashboardBuckets(profileId: String): List<AdaptiveBucket> = ModeFamily.entries.flatMap { mode ->
    GenreFamily.entries.map { genre -> AdaptiveBucket(profileId, mode, genre) }
}

/**
 * Un bucket como lo ofrece el selector: **con sus dos recuentos**, para que elegirlo no sea a ciegas
 * (docs/07 §8.1).
 *
 * @property observations las observaciones que el controlador ha visto en el bucket, tal como las cuenta
 *   su estado (`adaptive_state.observationCount`). Es el **acumulado del bucket** y no el de la ventana
 *   del ajuste (docs/03 §2.7): sirve para ordenar el selector y para decir cuántas hay, y **no** es el
 *   número con el que se decide si hay curva, que es el de la ventana ([ComprehensionChart.fitted]). 0 en
 *   un bucket sin estado, que es uno en el que nunca cerró una sesión que alimente la curva.
 * @property points las lecturas dibujables del bucket: medidas, dentro del análisis y con WPM en el eje.
 *   Pueden ser más que [observations] —el par son dos puntos y una observación— o más que cero con
 *   [observations] en cero: una lectura anterior al adaptativo se dibuja y no dejó fila.
 */
data class BucketOption(
    val bucket: AdaptiveBucket,
    val observations: Int,
    val points: Int,
)

/**
 * La velocidad sostenible: un WPM que **lleva su comprensión en la definición** (docs/07 §8.2). Es la
 * abscisa donde la curva del bucket cruza el objetivo, así que no se puede construir sin el objetivo y
 * **no se puede pintar como un WPM suelto**: eso es lo que hace que cumpla la regla 2 sin excepción.
 */
sealed interface SustainableSpeed {
    /** El objetivo con el que se cortó la curva, en las dos escalas (docs/07 §8.1). */
    val target: ComprehensionTarget

    /**
     * Hay velocidad sostenible.
     *
     * @property wpm la abscisa del cruce.
     * @property errorWpm **una** sigma (docs/04 §6.2), no el semiancho del 95 %: el nivel lo elige quien
     *   dibuja, multiplicando (≈1,96). Vale [PsychometricFit.MAX_ERROR] cuando el ajuste no trae
     *   covarianza, y eso significa «no se sabe» y no una banda ancha: lo distingue [hasErrorBand].
     * @property hasErrorBand si el ajuste trae covarianza con la que calcular una banda. En `false`, ni
     *   el ± ni la banda de la curva se dibujan: pintar el tope como banda sería enseñar una
     *   incertidumbre inventada.
     */
    data class At(
        val wpm: Double,
        val errorWpm: Double,
        val hasErrorBand: Boolean,
        override val target: ComprehensionTarget,
    ) : SustainableSpeed

    /**
     * El objetivo queda por encima de la asíntota ajustada: **ninguna velocidad lo alcanza**, ni leyendo
     * más despacio (docs/04 §6.2, `TARGET_UNREACHABLE`). El motor devuelve 0 en ese caso, y ese 0 es la
     * ausencia de una velocidad y no una velocidad de cero: aquí no hay número que enseñar, y una serie
     * de ceros no es una meseta.
     */
    data class Unreachable(
        val asymptote: Double,
        override val target: ComprehensionTarget,
    ) : SustainableSpeed
}

/**
 * El objetivo de comprensión en **las dos escalas**, que es lo que el gráfico de docs/07 §8.1 necesita
 * para no mentir: el eje es la comprensión **corregida por azar**, sobre la que se ajusta la curva, y el
 * objetivo se configura y se enseña en **bruta** (docs/10 §175a). Con `k = 4`, el 85 % bruto es el 80 %
 * corregido, y la línea va donde manda la conversión, no en el 85 % del eje.
 *
 * @property optionCount la *k* con la que se convirtió. Es la de la lectura medida más reciente del
 *   bucket, porque el objetivo se convierte con la *k* que congeló la sesión (docs/04 §6.2), y no la de
 *   la configuración de hoy.
 * @property mixedOptionCounts las lecturas del bucket **no tienen todas la misma *k***. Entonces el
 *   objetivo convertido no casa con todas las observaciones a la vez, y la línea es exacta solo para las
 *   de [optionCount]. Se dice; no se promedian las *k*.
 */
data class ComprehensionTarget(
    val raw: Double,
    val corrected: Double,
    val optionCount: Int,
    val mixedOptionCounts: Boolean = false,
) {
    companion object {
        /**
         * El objetivo de **hoy** convertido con la *k* de los ajustes. Es lo que usan las tarjetas cuyo
         * número viene del estado guardado del adaptativo —la serie de la sostenible y el mapa de calor—,
         * porque ni `adaptive_state` ni `adaptive_update` guardan el objetivo con el que se calcularon
         * (docs/03 §2.7): cada número es coherente con el suyo y la línea que se dibuja al lado es la de
         * ahora. El gráfico de §8.1, que sí tiene lecturas delante, convierte con la *k* de la más reciente.
         */
        fun ofToday(prefs: UserPreferences): ComprehensionTarget = ComprehensionTarget(
            raw = prefs.comprehensionTarget,
            corrected = corrected(prefs.comprehensionTarget, prefs.optionCount),
            optionCount = prefs.optionCount,
        )
    }
}

/**
 * La curva de un bucket, o por qué no hay ninguna.
 *
 * Sellado para que la rama flaca tenga que escribirse: «Un bucket flaco no se disimula» (docs/07 §8.1).
 */
sealed interface BucketCurve {
    /**
     * La curva **reajustada** sobre las observaciones guardadas del bucket (docs/03 §6: los agregados
     * pesados se calculan fuera de SQL).
     *
     * @property fit el ajuste entero, para que quien dibuje pregunte la banda punto a punto
     *   (`PsychometricFit.predictError`) en vez de reimplementar la logística. **Antes de dibujar la
     *   banda hay que mirar `fit.hasErrorBand`**.
     * @property observations las observaciones que entraron.
     * @property sustainable la velocidad sostenible de este ajuste, con su objetivo dentro.
     *
     * **Esta curva no es exactamente la que gobierna el entrenamiento**, y hay que decirlo donde se
     * enseñen las dos. El controlador ajusta sobre su propia ventana y con el prior del bucket en el
     * momento de cada cierre; esta se ajusta ahora, con el prior guardado y las observaciones que se están
     * enseñando. Dibujada sobre los puntos que se ven es la coherente con el gráfico; comparada con la
     * velocidad sostenible que enseña el perfil (`adaptive_state.sustainableWpm`, con su ± guardado),
     * puede no dar el mismo número (`PsychometricFit.predictError` lo cuenta entero).
     */
    data class Fitted(
        val fit: PsychometricFit,
        val observations: Int,
        val sustainable: SustainableSpeed,
    ) : BucketCurve

    /**
     * Menos observaciones que las que la curva necesita (ocho, docs/04 §6.2): **se enseñan los puntos y
     * se dice cuántos hay, sin curva, sin banda y sin sostenible** (docs/07 §8.1). Es la regla de §8.3
     * sobre tendencias con el umbral que pone la curva en vez de los cinco puntos.
     */
    data class NotEnoughObservations(
        val observations: Int,
        val needed: Int,
    ) : BucketCurve
}

/**
 * Todo lo que pinta el gráfico de docs/07 §8.1.
 *
 * @property options los buckets con algo que enseñar —con estado, con lecturas, o las dos cosas—, en el
 *   orden de [dashboardBuckets]. Vacío recién instalado.
 * @property selected el bucket elegido; null solo si [options] está vacío.
 * @property cloud la nube del bucket elegido: **lecturas medidas**, cada una con su comprensión dentro y
 *   con su modo, que es el símbolo del punto. De la más antigua a la más reciente.
 * @property curve la curva del bucket elegido, reajustada.
 * @property previous la curva de hace [ComprehensionChartRequest.previousObservations] observaciones del
 *   **mismo** bucket, para ver el desplazamiento; null si no se pidió. Siempre del mismo bucket: dos
 *   buckets no son dos momentos de lo mismo (docs/07 §8.1).
 * @property target la línea de objetivo, en las dos escalas.
 * @property leftOut las lecturas del bucket que **no** están en la nube, con su motivo (docs/07 §8.3).
 */
data class ComprehensionChart(
    val options: List<BucketOption> = emptyList(),
    val selected: AdaptiveBucket? = null,
    val cloud: List<DashboardReading.Measured> = emptyList(),
    val curve: BucketCurve = BucketCurve.NotEnoughObservations(observations = 0, needed = 0),
    val previous: BucketCurve? = null,
    val target: ComprehensionTarget? = null,
    val leftOut: LeftOutReadings = LeftOutReadings(),
)

/**
 * Qué gráfico se pide.
 *
 * @property bucket el bucket elegido en el selector; null abre **el que más observaciones tiene**, que es
 *   el único cuya curva dice algo, con un criterio determinista: más observaciones, después más puntos, y
 *   el empate lo rompe el orden de [dashboardBuckets] (G308).
 * @property previousObservations cuántas observaciones atrás se quiere la curva superpuesta («la curva de
 *   hace 20 sesiones», docs/07 §8.1); null o 0, ninguna.
 */
data class ComprehensionChartRequest(
    val bucket: AdaptiveBucket? = null,
    val previousObservations: Int? = null,
)

/**
 * El gráfico principal, al día (docs/07 §8.1).
 *
 * Lee cuatro cosas y las cruza: las sesiones, todos los pasos, el estado de cada bucket y los ajustes; y
 * de los ajustes del bucket elegido saca las observaciones con las que **reajusta** la curva.
 *
 * **Emite con cada escritura** de una sesión, de un paso o del adaptativo. Quien lo pinte lo recoge en un
 * `stateIn` con `WhileSubscribed`, como `:feature:stats`: el ajuste es iterativo y no conviene repetirlo
 * en cada recomposición.
 */
class ObserveComprehensionChart(
    private val dashboard: DashboardRepository,
    private val sessions: SessionRepository,
    private val adaptive: AdaptiveRepository,
    private val settings: SettingsRepository,
) {
    operator fun invoke(request: ComprehensionChartRequest = ComprehensionChartRequest()): Flow<ComprehensionChart> =
        combine(
            sessions.observeAll(),
            dashboard.observeSteps(),
            adaptive.observeStates(),
            settings.preferences.map { it.coherent() },
        ) { rows, steps, states, prefs ->
            chartOf(dashboardReadingsOf(rows, steps), states, prefs, request)
        }

    private suspend fun chartOf(
        readings: List<DashboardReading>,
        states: List<AdaptiveStateRecord>,
        prefs: UserPreferences,
        request: ComprehensionChartRequest,
    ): ComprehensionChart {
        val byBucket = readings.groupBy { it.context.bucket }
        val options = optionsOf(byBucket, states, request.bucket)
        val selected = request.bucket ?: options.firstOrNull()?.bucket ?: return ComprehensionChart()
        val order = dashboardBuckets(selected.profileId)
        val own = byBucket[selected].orEmpty()
        val cloud = own.filterIsInstance<DashboardReading.Measured>().filter { it.context.axisWpm != null }
        val target = targetOf(own, prefs)
        val config = adaptiveConfigOf(prefs, selected.modeFamily)
        val prior = states.firstOrNull { it.bucket == selected }?.priorCurve() ?: config.prior
        val skip = request.previousObservations ?: 0
        val updates = adaptive.observedUpdatesOf(selected, limit = config.window + skip)
        return ComprehensionChart(
            options = options.sortedBy { order.indexOf(it.bucket) },
            selected = selected,
            cloud = cloud,
            curve = curveOf(observationsIn(updates, skip = 0, config), prior, config, target),
            previous = skip.takeIf { it > 0 }
                ?.let { curveOf(observationsIn(updates, skip = it, config), prior, config, target) },
            target = target,
            leftOut = LeftOutReadings.of(own).copy(
                noSpeedAxis = own.count { it is DashboardReading.Measured && it.context.axisWpm == null },
            ),
        )
    }

    /**
     * Los buckets con algo que enseñar, **ordenados por lo que abre el selector**: más observaciones,
     * después más puntos, y el orden de [dashboardBuckets] como último desempate. La lista que sale en
     * [ComprehensionChart.options] se reordena después al orden de §92b; este orden solo elige el primero.
     */
    private fun optionsOf(
        byBucket: Map<AdaptiveBucket?, List<DashboardReading>>,
        states: List<AdaptiveStateRecord>,
        requested: AdaptiveBucket?,
    ): List<BucketOption> {
        // El bucket que pide el selector entra siempre, aunque esté vacío: si no, el gráfico enseñaría
        // como elegido uno que su propia lista de opciones no ofrece.
        val buckets = (byBucket.keys.filterNotNull() + states.map { it.bucket } + listOfNotNull(requested))
            .distinct()
        val profileId = buckets.firstOrNull()?.profileId ?: return emptyList()
        val order = dashboardBuckets(profileId)
        return buckets
            .map { bucket ->
                BucketOption(
                    bucket = bucket,
                    observations = states.firstOrNull { it.bucket == bucket }?.observationCount ?: 0,
                    points = byBucket[bucket].orEmpty()
                        .count { it is DashboardReading.Measured && it.context.axisWpm != null },
                )
            }
            .sortedWith(
                compareByDescending<BucketOption> { it.observations }
                    .thenByDescending { it.points }
                    .thenBy { order.indexOf(it.bucket) },
            )
    }

    /**
     * Las observaciones con las que se ajusta la curva, de la más antigua a la más reciente, saltándose
     * las [skip] más recientes: así sale «la curva de hace N observaciones» sin leer ningún `w50`
     * guardado, que no existe.
     *
     * Cada fila de `adaptive_update` con observación es **una** observación, ya con el par junto y con su
     * peso en ítems (docs/04 §6.6). Una fila cuyo WPM, comprensión o peso no valgan para el motor se
     * descarta en vez de romper: el motor rechaza una observación sin peso o sin velocidad, y una fila
     * así solo puede venir de un cierre anterior a las guardas de la fase 6.
     */
    private fun observationsIn(
        updates: List<AdaptiveUpdateRecord>,
        skip: Int,
        config: AdaptiveConfig,
    ): List<Observation> = updates.drop(skip).take(config.window).reversed().mapNotNull { it.toObservation() }

    private fun AdaptiveUpdateRecord.toObservation(): Observation? {
        val wpm = observedWpm?.takeIf { it > 0.0 }
        val value = observedComprehensionCorrected?.takeIf { it in 0.0..1.0 }
        val weight = observationWeight.takeIf { it > 0.0 }
        return if (wpm != null && value != null && weight != null) {
            Observation(wpm = wpm, comprehensionCorrected = value, weight = weight)
        } else {
            null
        }
    }

    private fun curveOf(
        observations: List<Observation>,
        prior: CurveParams,
        config: AdaptiveConfig,
        target: ComprehensionTarget,
    ): BucketCurve {
        if (observations.size < config.minObservationsForCurve) {
            return BucketCurve.NotEnoughObservations(observations.size, config.minObservationsForCurve)
        }
        val fit = PsychometricFit.fit(observations, prior, config)
        val wpm = fit.sustainableWpm(target.corrected)
        val sustainable = if (wpm <= 0.0) {
            SustainableSpeed.Unreachable(asymptote = fit.asymptote, target = target)
        } else {
            SustainableSpeed.At(
                wpm = wpm,
                errorWpm = fit.sustainableWpmError(target.corrected),
                hasErrorBand = fit.hasErrorBand,
                target = target,
            )
        }
        return BucketCurve.Fitted(fit = fit, observations = observations.size, sustainable = sustainable)
    }

    /**
     * El objetivo del gráfico: el **bruto** de los ajustes de hoy, que es el que el usuario cree tener
     * puesto, convertido con la *k* de la lectura medida más reciente del bucket (docs/04 §6.2). Sin
     * ninguna lectura medida, con la *k* de los ajustes.
     *
     * Lo que este método **no** hace: leer el objetivo que congeló cada sesión. La línea es una y es la
     * de hoy; las observaciones antiguas se leyeron con el objetivo que hubiera entonces, y eso mueve
     * dónde estaba el punto de operación, no dónde va la línea que se está enseñando.
     */
    private fun targetOf(
        readings: List<DashboardReading>,
        prefs: UserPreferences,
    ): ComprehensionTarget {
        val measured = readings.filterIsInstance<DashboardReading.Measured>().map { it.context }
        val optionCount = measured.lastOrNull()?.optionCount ?: prefs.optionCount
        return ComprehensionTarget(
            raw = prefs.comprehensionTarget,
            corrected = corrected(prefs.comprehensionTarget, optionCount),
            optionCount = optionCount,
            mixedOptionCounts = measured.map { it.optionCount }.distinct().size > 1,
        )
    }
}

private fun AdaptiveStateRecord.priorCurve() = CurveParams(
    asymptote = priorAsymptote,
    w50 = priorW50,
    slope = priorSlope,
)
