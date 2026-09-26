package app.lectio.feature.stats

import app.lectio.core.model.AdaptiveBucket
import app.lectio.core.model.GenreFamily
import app.lectio.core.model.ModeFamily
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRole
import app.lectio.core.model.TextGenre
import app.lectio.domain.BucketCurve
import app.lectio.domain.BucketOption
import app.lectio.domain.ComprehensionChart
import app.lectio.domain.ComprehensionTarget
import app.lectio.domain.DashboardReading
import app.lectio.domain.LeftOutReadings
import app.lectio.domain.ReadingContext
import app.lectio.domain.SustainableSpeed
import app.lectio.engine.adaptive.AdaptiveConfig
import app.lectio.engine.adaptive.CurveParams
import app.lectio.engine.adaptive.Observation
import app.lectio.engine.adaptive.PsychometricFit
import java.time.Instant
import kotlin.math.exp

/**
 * Las piezas del gráfico de docs/07 §8.1 para los tests y las capturas.
 *
 * **La curva se ajusta de verdad**, con `PsychometricFit.fit` sobre observaciones: no hay ninguna curva
 * falsa con parámetros a mano. Si se construyera con `curveOnly`, el ajuste no traería covarianza y las
 * capturas enseñarían siempre el caso «sin banda», que es justo el que no hay que dar por normal.
 *
 * El objetivo va con **k = 4** para que el número del documento —85 % bruto = 80 % corregido— salga en las
 * capturas tal cual, y `ComprehensionChartScaleTest` comprueba con `:engine:metrics` que esa conversión es
 * la de verdad y no una constante copiada aquí.
 */
internal object ComprehensionChartFixtures {

    val bucket = AdaptiveBucket("p", ModeFamily.WORD_BY_WORD, GenreFamily.INFORMATIVE)

    val target = ComprehensionTarget(raw = 0.85, corrected = 0.80, optionCount = 4)

    private val config = AdaptiveConfig()

    private val prior = CurveParams(asymptote = 0.92, w50 = 450.0, slope = 90.0)

    /** Una lectura medida: su WPM en el eje del bucket y su comprensión, que es la ordenada. */
    @Suppress("LongParameterList") // una lectura se identifica por todo lo que la distingue
    fun reading(
        wpm: Double,
        corrected: Double,
        mode: ReadingMode = ReadingMode.RSVP_ORP,
        inColumns: Boolean = false,
        probe: Boolean = false,
        stepIndex: Int = 0,
    ) = DashboardReading.Measured(
        context = context(wpm, mode, inColumns, probe, stepIndex),
        comprehensionRaw = corrected * 0.75 + 0.25,
        comprehensionCorrected = corrected,
        effectiveWpm = wpm * corrected,
        scoredItems = 6,
    )

    private fun context(
        wpm: Double,
        mode: ReadingMode,
        inColumns: Boolean,
        probe: Boolean,
        stepIndex: Int,
    ) = ReadingContext(
        sessionId = "s-${wpm.toInt()}-$stepIndex",
        stepIndex = stepIndex,
        at = Instant.parse("2026-09-20T09:00:00Z").plusSeconds(wpm.toLong()),
        mode = mode,
        inColumns = inColumns,
        genre = TextGenre.DIVULGACION,
        bucket = bucket,
        textId = "t",
        segmentDifficulty = 0.4,
        difficultyFormulaId = "inflesz_v1",
        planKind = SessionPlanKind.FULL,
        plannedBy = SessionOrigin.LEVEL_PROGRAM,
        role = if (probe) SessionRole.PROBE else SessionRole.STANDARD,
        requestedWpm = wpm.toInt(),
        axisWpm = wpm,
        achievedWpm = wpm,
        backtrackCount = 2,
        wordsPresented = 500,
        activeMillis = 60_000L,
        optionCount = 4,
    )

    /**
     * Una curva ajustada sobre [points] observaciones repartidas por el tramo, como las de un bucket con
     * historial. Con el prior de `AdaptiveConfig` la matriz normal no es singular, así que el ajuste **trae
     * banda**, que es el caso que hay que poder ver dibujado.
     */
    fun curve(
        points: Int = 12,
        shiftWpm: Double = 0.0,
    ): BucketCurve.Fitted {
        val observations = (0 until points).map { i ->
            val wpm = 300.0 + i * 40.0
            Observation(
                wpm = wpm,
                comprehensionCorrected = logistic(wpm - shiftWpm),
                weight = 6.0,
            )
        }
        val fit = PsychometricFit.fit(observations, prior, config)
        val wpm = fit.sustainableWpm(target.corrected)
        return BucketCurve.Fitted(
            fit = fit,
            observations = observations.size,
            sustainable = if (wpm <= 0.0) {
                SustainableSpeed.Unreachable(asymptote = fit.asymptote, target = target)
            } else {
                SustainableSpeed.At(
                    wpm = wpm,
                    errorWpm = fit.sustainableWpmError(target.corrected),
                    hasErrorBand = fit.hasErrorBand,
                    target = target,
                )
            },
        )
    }

    /** Un lector simulado con el codo en 470 WPM: los mismos números que el ejemplo de docs/04 §6.2. */
    private fun logistic(wpm: Double): Double = 0.9 / (1.0 + exp((wpm - 470.0) / 70.0))

    /**
     * Una curva cuya **asíntota queda por debajo del objetivo**: ninguna velocidad lo alcanza, ni leyendo
     * más despacio (`TARGET_UNREACHABLE`, docs/04 §6.2). El motor devuelve 0 y ese 0 es la ausencia de una
     * velocidad, que es lo que la pantalla tiene que decir sin enseñar ningún número.
     *
     * Se construye con `curveOnly` —la terna que congela `adaptive_state`, sin covarianza— y no ajustando:
     * bajar la asíntota a 0,72 por el ajuste pediría decenas de sesiones sintéticas contra el prior, y de
     * paso este caso enseña el otro que hay que ver dibujado, el de **sin banda**.
     */
    fun unreachableCurve(): BucketCurve.Fitted {
        val fit = PsychometricFit.curveOnly(
            params = CurveParams(asymptote = 0.72, w50 = 430.0, slope = 80.0),
            observationCount = 14,
            fitConfidence = 0.64,
        )
        val wpm = fit.sustainableWpm(target.corrected)
        check(wpm <= 0.0) { "esta fixture existe para el caso inalcanzable, y salió $wpm" }
        return BucketCurve.Fitted(
            fit = fit,
            observations = 14,
            sustainable = SustainableSpeed.Unreachable(asymptote = fit.asymptote, target = target),
        )
    }

    /** La nube del grupo con los dos modos de «palabra a palabra», que es el par de la sesión completa. */
    fun cloud(): List<DashboardReading.Measured> = listOf(
        reading(320.0, 0.88, ReadingMode.RSVP),
        reading(360.0, 0.86),
        reading(400.0, 0.84, ReadingMode.RSVP),
        reading(440.0, 0.81),
        reading(480.0, 0.74, ReadingMode.RSVP),
        reading(520.0, 0.68, probe = true),
        reading(560.0, 0.61, ReadingMode.RSVP),
        reading(600.0, 0.55),
    )

    fun options(): List<BucketOption> = listOf(
        BucketOption(bucket, observations = 12, points = 8),
        BucketOption(bucket.copy(genreFamily = GenreFamily.NARRATIVE), observations = 3, points = 4),
        BucketOption(bucket.copy(modeFamily = ModeFamily.FREE_PAGE), observations = 0, points = 2),
    )

    /** El gráfico completo: nube, curva con banda, objetivo y lecturas que se quedaron fuera. */
    fun chart(
        curve: BucketCurve = curve(),
        previous: BucketCurve? = null,
        cloud: List<DashboardReading.Measured> = cloud(),
    ) = ComprehensionChart(
        options = options(),
        selected = bucket,
        cloud = cloud,
        curve = curve,
        previous = previous,
        target = target,
        leftOut = LeftOutReadings(
            notMeasured = 2,
            excludedFromAnalysis = 1,
            inCount = 4,
            noSpeedAxis = 1,
        ),
    )
}
