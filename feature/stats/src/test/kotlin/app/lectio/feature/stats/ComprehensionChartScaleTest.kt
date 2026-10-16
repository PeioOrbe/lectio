package app.lectio.feature.stats

import app.lectio.core.model.ModeFamily
import app.lectio.core.model.ReadingMode
import app.lectio.domain.BucketCurve
import app.lectio.domain.ComprehensionChart
import app.lectio.domain.SustainableSpeed
import app.lectio.engine.adaptive.CurveParams
import app.lectio.engine.adaptive.PsychometricFit
import app.lectio.engine.metrics.corrected
import app.lectio.feature.stats.ComprehensionChartFixtures.bucket
import app.lectio.feature.stats.ComprehensionChartFixtures.chart
import app.lectio.feature.stats.ComprehensionChartFixtures.cloud
import app.lectio.feature.stats.ComprehensionChartFixtures.curve
import app.lectio.feature.stats.ComprehensionChartFixtures.reading
import app.lectio.feature.stats.ComprehensionChartFixtures.target
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldBeInstanceOf

/**
 * **Los tres sitios donde el gráfico de docs/07 §8.1 podría afirmar de más, y lo que lo impide.**
 *
 * 1. **La línea de objetivo.** El eje es la comprensión corregida por azar y el objetivo se configura en
 *    bruta: la línea va donde manda la conversión (docs/10 §175a). Poner el 85 % del eje sería un objetivo
 *    más exigente del que el lector cree tener puesto, y aquí se comprueba con `:engine:metrics` que el
 *    80 % del que hablan los documentos es esa conversión y no un número copiado en una fixture.
 * 2. **La curva fuera del tramo con lecturas.** Se muestrea solo entre la lectura más lenta y la más
 *    rápida del grupo: más allá, la forma la impone el modelo —`predictError` avisa de que muy por encima
 *    de `w50` la banda se cierra sola— y dibujarla haría pasar por dato la rigidez de una fórmula.
 * 3. **La banda sin covarianza.** Sin ella `predictError` devuelve su tope, que significa «no se sabe»:
 *    los extremos de la banda salen nulos y no se dibuja ninguna, en vez de una franja de ancho máximo que
 *    se leería como una incertidumbre calculada.
 *
 * Y el cuarto, que es el simétrico (G315): **nada de esto dice que no se pueda medir lo que sí se puede.**
 * Sin puntos no hay escala, y eso no borra la curva ni sus observaciones; con pocas observaciones se
 * dibujan los puntos, que existen.
 */
class ComprehensionChartScaleTest : StringSpec({

    "la conversión del objetivo es la de :engine:metrics, no un número copiado" {
        // El «85 % bruto = 80 % corregido» de docs/07 §8.1 con k = 4. Si esta línea falla, la fixture
        // miente y con ella todas las capturas.
        corrected(target.raw, target.optionCount) shouldBe (target.corrected plusOrMinus 1e-9)
    }

    "la línea de objetivo va en la comprensión corregida y no en la bruta" {
        val scale = comprehensionChartScaleOf(chart()).shouldNotBeNull()
        val atCorrected = scale.yFractionOf(target.corrected)
        val atRaw = scale.yFractionOf(target.raw)
        withClue("con k = 4 la bruta queda cinco puntos por encima: si coincidieran, el eje sería el otro") {
            atCorrected shouldNotBe atRaw
            // La fracción se mide desde arriba: más comprensión, menos fracción.
            (atRaw < atCorrected) shouldBe true
        }
    }

    "ningún punto de la nube se sale del lienzo" {
        val scale = comprehensionChartScaleOf(chart()).shouldNotBeNull()
        cloud().forEach { point ->
            val x = scale.xFractionOf(checkNotNull(point.context.axisWpm))
            val y = scale.yFractionOf(point.comprehensionCorrected)
            withClue("$point") {
                (x in 0f..1f) shouldBe true
                (y in 0f..1f) shouldBe true
            }
        }
    }

    "el eje se estira hasta la velocidad sostenible, para que su marca quepa" {
        val fitted = curve()
        val speed = fitted.sustainable.shouldBeInstanceOf<SustainableSpeed.At>()
        val scale = comprehensionChartScaleOf(chart(curve = fitted)).shouldNotBeNull()
        withClue("la flecha de §8.1 va en el eje: si el cruce quedara fuera, no habría dónde dibujarla") {
            (speed.wpm in scale.minWpm..scale.maxWpm) shouldBe true
        }
    }

    "el tramo con lecturas ocupa al menos la mitad del eje: el gráfico es de lo que se ha leído" {
        val scale = comprehensionChartScaleOf(chart()).shouldNotBeNull()
        val observed = scale.observedToWpm - scale.observedFromWpm
        val axis = scale.maxWpm - scale.minWpm
        withClue("observado $observed de un eje de $axis") { (observed / axis >= 0.5) shouldBe true }
    }

    "la curva no se muestrea fuera del tramo en el que hay lecturas" {
        val fitted = curve()
        val scale = comprehensionChartScaleOf(chart(curve = fitted)).shouldNotBeNull()
        val samples = comprehensionCurveSamples(fitted.fit, scale.observedFromWpm, scale.observedToWpm)
        samples.first().wpm shouldBe (scale.observedFromWpm plusOrMinus 1e-9)
        samples.last().wpm shouldBe (scale.observedToWpm plusOrMinus 1e-9)
        withClue("el tramo con lecturas es más estrecho que el eje, que además redondea a cincuentas") {
            scale.observedFromWpm shouldBe (320.0 plusOrMinus 1e-9)
            scale.observedToWpm shouldBe (600.0 plusOrMinus 1e-9)
        }
    }

    "una sostenible dentro del tramo leído no se anuncia como extrapolación, y una de fuera sí" {
        val scale = comprehensionChartScaleOf(chart()).shouldNotBeNull()
        scale.isOutsideObserved(450.0) shouldBe false
        scale.isOutsideObserved(scale.observedToWpm + 1.0) shouldBe true
        scale.isOutsideObserved(scale.observedFromWpm - 1.0) shouldBe true
    }

    "el ajuste de las fixtures trae banda: las capturas no enseñan el caso degenerado por descuido" {
        val fitted = curve()
        fitted.fit.hasErrorBand shouldBe true
        comprehensionCurveSamples(fitted.fit, 320.0, 600.0).forEach { it.low.shouldNotBeNull() }
    }

    "sin covarianza no hay banda que dibujar, y no una banda de ancho máximo" {
        // La curva que `adaptive_state` congela: la terna sin la matriz (docs/03 §2.7).
        val withoutBand = PsychometricFit.curveOnly(
            params = CurveParams(asymptote = 0.9, w50 = 470.0, slope = 70.0),
            observationCount = 12,
            fitConfidence = 0.6,
        )
        withoutBand.hasErrorBand shouldBe false
        comprehensionCurveSamples(withoutBand, 320.0, 600.0).forEach {
            it.low.shouldBeNull()
            it.high.shouldBeNull()
        }
    }

    "sin ninguna lectura dibujable no hay escala, y eso no borra la curva" {
        val empty = chart(cloud = emptyList())
        withClue("unos ejes sin puntos parecerían una medida que salió plana") {
            comprehensionChartScaleOf(empty).shouldBeNull()
        }
        withClue("las observaciones existen aunque sus lecturas no se puedan dibujar (G315)") {
            empty.curve.shouldBeInstanceOf<BucketCurve.Fitted>()
        }
    }

    "con todas las lecturas al mismo WPM el eje sigue teniendo anchura" {
        val flat = ComprehensionChart(
            selected = bucket,
            cloud = listOf(reading(420.0, 0.8), reading(420.0, 0.78)),
            curve = BucketCurve.NotEnoughObservations(observations = 2, needed = 8),
            target = target,
        )
        val scale = comprehensionChartScaleOf(flat).shouldNotBeNull()
        (scale.maxWpm > scale.minWpm) shouldBe true
        (scale.xFractionOf(420.0) in 0f..1f) shouldBe true
    }

    "el eje vertical nunca se sale de 0 a 100 % y tiene altura mínima" {
        val tight = ComprehensionChart(
            selected = bucket,
            cloud = listOf(reading(400.0, 0.99), reading(420.0, 0.995)),
            curve = BucketCurve.NotEnoughObservations(observations = 2, needed = 8),
        )
        val scale = comprehensionChartScaleOf(tight).shouldNotBeNull()
        (scale.maxComprehension <= 1.0) shouldBe true
        (scale.minComprehension >= 0.0) shouldBe true
        withClue("dos puntos casi iguales no se dibujan uno arriba y otro abajo del todo") {
            (scale.maxComprehension - scale.minComprehension >= 0.19) shouldBe true
        }
    }

    "las marcas de los ejes caen dentro del tramo y no se quedan en una sola" {
        val scale = comprehensionChartScaleOf(chart()).shouldNotBeNull()
        val speeds = comprehensionWpmTicks(scale)
        (speeds.size > 1) shouldBe true
        speeds.forEach { (it.toDouble() in scale.minWpm..scale.maxWpm) shouldBe true }
        val axis = comprehensionAxisTicks(scale)
        (axis.size >= 2) shouldBe true
        axis.forEach {
            withClue("marca en $it, eje ${scale.minComprehension}..${scale.maxComprehension}") {
                (it >= scale.minComprehension - 1e-9 && it <= scale.maxComprehension + 1e-9) shouldBe true
            }
        }
    }

    "el símbolo distingue los dos modos de un mismo grupo, que es el par con y sin ORP" {
        val orp = comprehensionPointSymbolOf(ReadingMode.RSVP_ORP, inColumns = false)
        val plain = comprehensionPointSymbolOf(ReadingMode.RSVP, inColumns = false)
        withClue("docs/07 §8.1 los dibuja como ● y ○ justo para poder ver el par en el mismo gráfico") {
            orp shouldNotBe plain
        }
    }

    "el texto en dos columnas no comparte símbolo con la condición de control (G90)" {
        val columns = comprehensionPointSymbolOf(ReadingMode.CONVENTIONAL, inColumns = true)
        val single = comprehensionPointSymbolOf(ReadingMode.CONVENTIONAL, inColumns = false)
        columns shouldNotBe single
        withClue("y tampoco con el otro modo de su familia, el test de velocidad") {
            columns shouldNotBe comprehensionPointSymbolOf(ReadingMode.SPEED_TEST, inColumns = false)
        }
    }

    "dentro de cada familia de modo no se repite ningún símbolo" {
        // Es la condición que hace que el símbolo sirva de algo: en la nube de un grupo solo hay modos de
        // una familia, y dos modos con la misma forma serían indistinguibles.
        ReadingMode.entries
            .mapNotNull { mode -> ModeFamily.of(mode)?.let { it to mode } }
            .groupBy({ it.first }, { it.second })
            .forEach { (family, modes) ->
                val symbols = modes.flatMap { mode ->
                    // El modo 1 aporta dos: en una columna y en dos (docs/10 §119c).
                    val variants = if (mode == ReadingMode.CONVENTIONAL) listOf(false, true) else listOf(false)
                    variants.map { comprehensionPointSymbolOf(mode, inColumns = it) }
                }
                withClue("$family: $symbols") { symbols.distinct().size shouldBe symbols.size }
            }
    }

    "la lectura en páginas no tiene familia y, si llegara a la nube, saldría rara y con su nombre (G576)" {
        // No llega: sin familia no tiene bucket. La cruz es lo que se ve de un modo que no debería estar.
        ModeFamily.of(ReadingMode.COMFORT).shouldBeNull()
        comprehensionPointSymbolOf(ReadingMode.COMFORT, inColumns = false) shouldBe ComprehensionPointSymbol.CROSS
        withClue("y se llama distinto de cualquier otro modo, no «otro modo» ni el nombre de otro") {
            val labels = ReadingMode.entries.map { cardReadingModeLabel(it, inColumns = false) }
            labels.distinct().size shouldBe labels.size
            cardReadingModeLabel(ReadingMode.COMFORT, inColumns = true) shouldBe R.string.stats_mode_comfort
        }
    }

    "la leyenda nombra cada cosa que hay en la nube, una vez" {
        val kinds = comprehensionPointKindsOf(chart())
        kinds.map { it.mode }.distinct() shouldContainExactly listOf(ReadingMode.RSVP, ReadingMode.RSVP_ORP)
        kinds.size shouldBe 2
    }
})
