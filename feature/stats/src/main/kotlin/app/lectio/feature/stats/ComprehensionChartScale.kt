package app.lectio.feature.stats

import app.lectio.core.model.ReadingMode
import app.lectio.domain.BucketCurve
import app.lectio.domain.ComprehensionChart
import app.lectio.domain.SustainableSpeed
import app.lectio.engine.adaptive.PsychometricFit
import kotlin.math.ceil
import kotlin.math.floor

/*
 * La aritmética del gráfico principal de docs/07 §8.1: qué tramo de cada eje se dibuja, dónde cae cada
 * valor y hasta dónde llega la curva. Todo aquí es Kotlin puro y sin Compose **a propósito**, para que
 * las tres cosas que este gráfico puede mentir se puedan probar en un test de JVM y no en una captura:
 *
 * 1. **El eje es la comprensión corregida por azar y el objetivo se configura en bruta** (docs/07 §8.1,
 *    docs/10 §175a). La línea va en `target.corrected`, nunca en `target.raw`: con k = 4 el 85 % bruto es
 *    el 80 % corregido, y ponerla en el 85 % del eje sería un objetivo distinto —más exigente— del que el
 *    lector cree tener puesto. Aquí no se convierte nada: [ComprehensionTarget] trae las dos escalas
 *    hechas, y este fichero solo elige cuál va al eje.
 * 2. **Ningún punto se sale del lienzo.** El tramo de cada eje se calcula desde los datos que se van a
 *    dibujar, no desde el 70–100 % del dibujo de §8.1, que es un ejemplo: una comprensión corregida puede
 *    ser 0,3, y recortarla en el borde inferior sería enseñar una lectura mejor de lo que fue.
 * 3. **La curva no se dibuja fuera del rango en el que hay lecturas** ([ComprehensionChartScale.observedFromWpm]
 *    y [observedToWpm]). Más allá, la forma la impone el modelo y no los datos: `PsychometricFit.predictError`
 *    lo dice entero —muy por encima de `w50` el modelo fuerza `C → 0` sea cual sea la terna, así que la
 *    banda se cierra sola y engaña por estrecha—. El eje sí puede llegar más lejos, porque la velocidad
 *    sostenible se marca donde caiga.
 *
 * Lo que este fichero **no** hace: no ajusta nada ni decide si hay curva. Eso es `ObserveComprehensionChart`
 * en `:domain`, y [BucketCurve] es un sellado justo para que la rama sin curva tenga que escribirse.
 */

/**
 * El tramo de los dos ejes del gráfico, en unidades de los datos.
 *
 * @property minWpm y [maxWpm] el tramo del eje horizontal, que puede ser más ancho que el de las lecturas
 *   para que quepa la marca de la velocidad sostenible.
 * @property minComprehension y [maxComprehension] el tramo del eje vertical, en comprensión **corregida
 *   por azar**, que es la escala en la que se ajusta la curva.
 * @property observedFromWpm y [observedToWpm] el tramo en el que **hay lecturas** de este bucket: es el
 *   único en el que se dibuja la curva y su banda.
 */
internal data class ComprehensionChartScale(
    val minWpm: Double,
    val maxWpm: Double,
    val minComprehension: Double,
    val maxComprehension: Double,
    val observedFromWpm: Double,
    val observedToWpm: Double,
) {
    init {
        require(maxWpm > minWpm) { "el eje de velocidad tiene que tener anchura: $minWpm..$maxWpm" }
        require(maxComprehension > minComprehension) {
            "el eje de comprensión tiene que tener altura: $minComprehension..$maxComprehension"
        }
    }

    /** Dónde cae [wpm] de izquierda (0) a derecha (1). Sin recortar: quien dibuja decide qué hace fuera. */
    fun xFractionOf(wpm: Double): Float = ((wpm - minWpm) / (maxWpm - minWpm)).toFloat()

    /**
     * Dónde cae una comprensión **corregida** de arriba (0) a abajo (1). Invertida porque los lienzos
     * crecen hacia abajo y el eje del dibujo de §8.1 crece hacia arriba.
     */
    fun yFractionOf(comprehensionCorrected: Double): Float {
        val span = maxComprehension - minComprehension
        return ((maxComprehension - comprehensionCorrected) / span).toFloat()
    }

    /**
     * Si [wpm] cae fuera del tramo con lecturas. Se pregunta de la velocidad sostenible: cuando su cruce
     * cae fuera, el número sale de extrapolar la curva a un sitio donde no se ha leído, y eso se dice.
     */
    fun isOutsideObserved(wpm: Double): Boolean = wpm < observedFromWpm || wpm > observedToWpm

    /**
     * Si hay **tramo en el que dibujar una curva**: dos velocidades distintas. Con todas las lecturas a la
     * misma, [comprehensionCurveSamples] devuelve la lista vacía y no se dibuja ni curva ni banda, así que
     * la leyenda tampoco puede anunciarlas: una leyenda de dos cosas que no están en el dibujo hace dudar
     * de lo que sí está. Es la **misma** condición que corta el muestreo, y no una parecida.
     */
    val hasCurveSpan: Boolean get() = observedToWpm > observedFromWpm
}

/**
 * El tramo de los ejes de [chart], o **null si no hay ningún punto que dibujar**.
 *
 * Null no es un caso raro que haya que tapar: es el bucket recién estrenado, y también el que solo tiene
 * lecturas medidas sin velocidad en su eje (`LeftOutReadings.noSpeedAxis`). Con null no se dibuja ningún
 * lienzo y se dice lo que hay, que es lo que pide docs/07 §8.3; **no** se dibuja una curva sola. Una curva
 * ajustada sin puntos a la vista es posible —las observaciones viven en `adaptive_update` y una lectura
 * migrada pudo no dejar paso dibujable—, y en ese caso el gráfico enseña su velocidad sostenible como
 * cifra, con su comprensión en la definición, y ningún lienzo con una escala inventada.
 */
internal fun comprehensionChartScaleOf(chart: ComprehensionChart): ComprehensionChartScale? {
    val speeds = chart.cloud.mapNotNull { it.context.axisWpm }
    if (speeds.isEmpty()) return null
    val observedFrom = speeds.min()
    val observedTo = speeds.max()
    // `as?` y no un smart cast: `curve` es una propiedad pública de :domain y no se estabiliza sola.
    val crossing = ((chart.curve as? BucketCurve.Fitted)?.sustainable as? SustainableSpeed.At)?.wpm
    val stretch = (observedTo - observedFrom) * MAX_AXIS_STRETCH
    // El cruce entra en el eje para que su flecha quepa, pero **con tope**: una sostenible extrapolada muy
    // lejos estiraría el eje hasta apretar toda la nube contra un borde, y entonces el gráfico de lo que se
    // ha leído dejaría de leerse por un número que además ya se avisa como extrapolación
    // ([ComprehensionChartScale.isOutsideObserved]). Cuando no cabe, el eje se queda y la flecha no se dibuja.
    val low = minOf(observedFrom, (crossing ?: observedFrom).coerceAtLeast(observedFrom - stretch))
    val high = maxOf(observedTo, (crossing ?: observedTo).coerceAtMost(observedTo + stretch))
    val min = (floor(low / WPM_ROUND) * WPM_ROUND).coerceAtLeast(0.0)
    val max = ceil(high / WPM_ROUND) * WPM_ROUND
    val vertical = comprehensionSpanOf(
        chart.cloud.map { it.comprehensionCorrected } +
            listOfNotNull(chart.target?.corrected) +
            curveValuesIn(chart.curve, observedFrom, observedTo) +
            curveValuesIn(chart.previous, observedFrom, observedTo),
    )
    return ComprehensionChartScale(
        minWpm = min,
        // El eje horizontal nunca es un punto: con todas las lecturas al mismo WPM se le da anchura mínima.
        maxWpm = if (max - min < MIN_WPM_SPAN) min + MIN_WPM_SPAN else max,
        minComprehension = vertical.first,
        maxComprehension = vertical.second,
        observedFromWpm = observedFrom,
        observedToWpm = observedTo,
    )
}

/**
 * El tramo vertical: de la menor a la mayor de [values] con un margen, redondeado a múltiplos de
 * [COMPREHENSION_STEP] y recortado a 0..1, que es donde vive una comprensión. Con una altura mínima para
 * que dos puntos casi iguales no se dibujen uno arriba y otro abajo del todo, que es el mismo error que
 * `seriesHeights` de los ejercicios tuvo que arreglar.
 */
private fun comprehensionSpanOf(values: List<Double>): Pair<Double, Double> {
    val low = (values.min() - COMPREHENSION_PAD).coerceIn(0.0, 1.0)
    val high = (values.max() + COMPREHENSION_PAD).coerceIn(0.0, 1.0)
    var bottom = (floor(low / COMPREHENSION_STEP) * COMPREHENSION_STEP).coerceAtLeast(0.0)
    var top = (ceil(high / COMPREHENSION_STEP) * COMPREHENSION_STEP).coerceAtMost(1.0)
    if (top - bottom < MIN_COMPREHENSION_SPAN) {
        val grow = (MIN_COMPREHENSION_SPAN - (top - bottom)) / 2.0
        bottom = (bottom - grow).coerceAtLeast(0.0)
        top = (bottom + MIN_COMPREHENSION_SPAN).coerceAtMost(1.0)
        bottom = top - MIN_COMPREHENSION_SPAN
    }
    return bottom to top
}

/** Lo que la curva predice dentro del tramo con lecturas, para que el eje vertical la deje entera dentro. */
private fun curveValuesIn(
    curve: BucketCurve?,
    fromWpm: Double,
    toWpm: Double,
): List<Double> {
    val fitted = curve as? BucketCurve.Fitted ?: return emptyList()
    return comprehensionCurveSamples(fitted.fit, fromWpm, toWpm).map { it.value }
}

/**
 * Las marcas del eje horizontal: múltiplos del primer paso de [WPM_STEPS] que deje como mucho
 * [MAX_TICKS] marcas, como el «250 350 450 …» de docs/07 §8.1.
 */
internal fun comprehensionWpmTicks(scale: ComprehensionChartScale): List<Int> {
    val span = scale.maxWpm - scale.minWpm
    val step = WPM_STEPS.firstOrNull { span / it <= MAX_TICKS } ?: WPM_STEPS.last()
    val first = ceil(scale.minWpm / step - TICK_EPSILON).toInt() * step
    val last = floor(scale.maxWpm / step + TICK_EPSILON).toInt() * step
    return if (last < first) emptyList() else (first..last step step).toList()
}

/**
 * Las marcas del eje vertical, en comprensión corregida, con el mismo criterio: el paso más fino de
 * [COMPREHENSION_STEPS] que no pase de [MAX_TICKS] marcas.
 *
 * El tope importa más aquí que en el otro eje: con la letra del sistema al 200 % nueve marcas verticales se
 * solapan, y dos marcas pisadas se leen peor que cuatro separadas.
 */
internal fun comprehensionAxisTicks(scale: ComprehensionChartScale): List<Double> {
    val span = scale.maxComprehension - scale.minComprehension
    val step = COMPREHENSION_STEPS.firstOrNull { span / it <= MAX_TICKS } ?: COMPREHENSION_STEPS.last()
    return ticksBetween(scale.minComprehension, scale.maxComprehension, step)
}

private fun ticksBetween(
    min: Double,
    max: Double,
    step: Double,
): List<Double> {
    val first = ceil(min / step - TICK_EPSILON).toInt()
    val last = floor(max / step + TICK_EPSILON).toInt()
    return if (last < first) emptyList() else (first..last).map { it * step }
}

/**
 * Un punto de la curva ajustada con su banda.
 *
 * @property low y [high] los extremos de la banda, o **null si el ajuste no trae covarianza**
 *   (`PsychometricFit.hasErrorBand` en `false`). Null es «no se sabe» y no una banda de anchura cero:
 *   `predictError` devuelve su tope en ese caso, y pintar el tope como banda sería enseñar una
 *   incertidumbre inventada.
 */
internal data class ComprehensionCurveSample(
    val wpm: Double,
    val value: Double,
    val low: Double?,
    val high: Double?,
)

/**
 * La curva de [fit] muestreada entre [fromWpm] y [toWpm], con su banda del 95 % cuando la hay.
 *
 * El 95 % sale de multiplicar por [CONFIDENCE_Z] el error típico que devuelve `predictError`, que es
 * **una** sigma y no un semiancho ya calculado: su KDoc avisa de que una leyenda que etiquete
 * `±predictError` como «95 %» estaría afirmando de más. La leyenda de este gráfico dice las dos cosas,
 * el nivel y el multiplicador.
 *
 * Vacía si el tramo no tiene anchura: con una sola lectura no hay dónde dibujar una curva.
 */
internal fun comprehensionCurveSamples(
    fit: PsychometricFit,
    fromWpm: Double,
    toWpm: Double,
): List<ComprehensionCurveSample> {
    if (toWpm <= fromWpm) return emptyList()
    val band = fit.hasErrorBand
    return (0..CURVE_SAMPLES).map { i ->
        val wpm = fromWpm + (toWpm - fromWpm) * i.toDouble() / CURVE_SAMPLES
        val value = fit.predict(wpm)
        val half = if (band) CONFIDENCE_Z * fit.predictError(wpm) else 0.0
        ComprehensionCurveSample(
            wpm = wpm,
            value = value,
            low = if (band) (value - half).coerceAtLeast(0.0) else null,
            high = if (band) (value + half).coerceAtMost(1.0) else null,
        )
    }
}

/**
 * Qué produjo un punto de la nube: su modo, y si leyó en dos columnas.
 *
 * Las dos cosas y no solo el modo, porque el texto continuo en dos columnas se guarda con el modo 1 y
 * **no es la condición de control**: en todo lo que separa por modo va aparte (G90, docs/10 §119c), y un
 * símbolo compartido con la lectura convencional juntaría en el ojo dos condiciones que las estadísticas
 * separan.
 */
internal data class ComprehensionPointKind(
    val mode: ReadingMode,
    val inColumns: Boolean,
) {
    val symbol: ComprehensionPointSymbol get() = comprehensionPointSymbolOf(mode, inColumns)
}

/**
 * La forma con la que se dibuja un punto. **El símbolo, y no el color, es lo que dice qué modo lo
 * produjo**: docs/07 §8.1 usa ● y ○ justo por eso, y en escala de grises o para un lector daltónico un
 * color no distingue nada (docs/07 §10).
 */
internal enum class ComprehensionPointSymbol {
    /** ● del dibujo de §8.1. */
    FILLED,

    /** ○ del dibujo de §8.1. */
    HOLLOW,

    /** El texto continuo en dos columnas, que no es la lectura convencional. */
    SQUARE,

    /**
     * Un modo que no debería estar en ninguna nube. No se llega aquí hoy: un modo sin familia no tiene
     * bucket (`ModeFamily.of` devuelve null) y `ReadingContext.bucket` es null, así que su lectura no
     * entra en ningún bucket del selector. Existe para que un modo nuevo que se olvide de decir su
     * familia salga **visible y raro** en el gráfico en vez de invisible o disfrazado de otro.
     */
    CROSS,
}

/**
 * El símbolo de cada modo. Dentro de una familia hay más de un modo —palabra a palabra lleva RSVP y RSVP
 * con ORP, que es justo el par de la sesión completa— y el gráfico los distingue (docs/07 §8.1, docs/10
 * §92b); el reparto de formas es por familia, así que en la nube de un bucket no se repite ninguna.
 *
 * [inColumns] solo separa la lectura convencional, que es el único modo con variante en dos columnas
 * (docs/10 §119c: el modo 1 con `columnCount = 2`). En los demás se ignora, y el `when` lo dice en voz
 * alta en vez de dejarlo a la lectura del orden de las ramas.
 */
internal fun comprehensionPointSymbolOf(
    mode: ReadingMode,
    inColumns: Boolean,
): ComprehensionPointSymbol = when (mode) {
    ReadingMode.CONVENTIONAL ->
        if (inColumns) ComprehensionPointSymbol.SQUARE else ComprehensionPointSymbol.FILLED

    ReadingMode.RSVP_ORP,
    ReadingMode.CHUNKED,
    ReadingMode.GUIDED_FIXATIONS,
    -> ComprehensionPointSymbol.FILLED

    ReadingMode.RSVP,
    ReadingMode.CONVENTIONAL_PACED,
    ReadingMode.SPEED_TEST,
    -> ComprehensionPointSymbol.HOLLOW

    ReadingMode.PERIPHERAL_DRILL,
    ReadingMode.COMPREHENSION_TEST,
    ReadingMode.ADAPTIVE,
    ReadingMode.SKIMMING,
    // la lectura en páginas no tiene familia ni lecturas en el panel (G578): si apareciera, se vería rara
    ReadingMode.COMFORT,
    -> ComprehensionPointSymbol.CROSS
}

/** Lo que hay en la nube, sin repetir: una entrada de leyenda por cada cosa que se dibuja. */
internal fun comprehensionPointKindsOf(chart: ComprehensionChart): List<ComprehensionPointKind> =
    chart.cloud.map { ComprehensionPointKind(it.context.mode, it.context.inColumns) }.distinct()

/** El multiplicador del 95 % sobre el error típico que devuelve `PsychometricFit.predictError`. */
internal const val CONFIDENCE_Z = 1.96

/** Cuántas observaciones atrás va la curva superpuesta de docs/07 §8.1 («la curva de hace 20 sesiones»). */
internal const val PREVIOUS_OBSERVATIONS = 20

/** Puntos con los que se traza la curva: bastantes para que no se vean los tramos rectos. */
private const val CURVE_SAMPLES = 48

/** El eje horizontal se redondea a múltiplos de esto, y su anchura mínima. */
private const val WPM_ROUND = 50.0
private const val MIN_WPM_SPAN = 100.0

/**
 * Cuánto puede estirarse el eje horizontal más allá del tramo con lecturas, en fracciones de ese tramo,
 * para que quepa la marca de la velocidad sostenible. Con este tope, el tramo leído siempre ocupa al menos
 * la mitad del eje: el gráfico es de lo que se ha leído.
 */
private const val MAX_AXIS_STRETCH = 0.5

/** El eje vertical, a múltiplos de esto, con este margen y esta altura mínima. */
private const val COMPREHENSION_STEP = 0.05
private const val COMPREHENSION_PAD = 0.02
private const val MIN_COMPREHENSION_SPAN = 0.2

/** Los pasos que puede tener cada eje, de más fino a más grueso, y cuántas marcas se admiten. */
private val WPM_STEPS = listOf(25, 50, 100, 200, 250, 500, 1000)
private val COMPREHENSION_STEPS = listOf(0.05, 0.1, 0.2, 0.25, 0.5)
private const val MAX_TICKS = 5

/** Margen para que un valor que cae justo en una marca no se pierda por el redondeo binario. */
private const val TICK_EPSILON = 1e-9
