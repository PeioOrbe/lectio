package app.lectio.feature.stats

import app.lectio.core.model.AdaptiveBucket
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.DrillType
import app.lectio.core.model.GenreFamily
import app.lectio.core.model.ModeFamily
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRole
import app.lectio.core.model.TextGenre
import app.lectio.domain.ComprehensionTarget
import app.lectio.domain.DashboardReading
import app.lectio.domain.DashboardTrend
import app.lectio.domain.DrillCard
import app.lectio.domain.DrillThresholdPoint
import app.lectio.domain.EffectiveSpeedPoint
import app.lectio.domain.EmptyCellReason
import app.lectio.domain.FitObservations
import app.lectio.domain.GenreHeatCell
import app.lectio.domain.LeftOutPasses
import app.lectio.domain.ReadingContext
import app.lectio.domain.RetentionCensus
import app.lectio.domain.RetentionPoint
import app.lectio.domain.SustainableBand
import app.lectio.domain.SustainablePoint
import app.lectio.domain.TargetOfToday
import app.lectio.engine.drills.staircase.ParameterUnit
import app.lectio.engine.metrics.RetentionGroup
import app.lectio.engine.metrics.ScoreFormula
import java.time.Duration
import java.time.Instant

/*
 * Lo que las tarjetas del panel necesitan para posar: tipos de `:domain` armados a mano.
 *
 * Se construyen los tipos **de verdad** y no dobles, porque la mitad de lo que hay que probar lo garantiza
 * el propio tipo —`ComprehensionDot` no admite un punto sin comprensión, `RetentionCensus` no admite un
 * denominador de cero— y un doble se saltaría justo eso.
 */
@Suppress("LongParameterList") // cada hecho con su nombre y un valor neutro: la prueba pone solo los suyos
internal object CardFixtures {

    val AT: Instant = Instant.parse("2026-09-20T09:00:00Z")

    fun bucket(
        mode: ModeFamily = ModeFamily.WORD_BY_WORD,
        genre: GenreFamily = GenreFamily.NARRATIVE,
    ) = AdaptiveBucket(profileId = "local", modeFamily = mode, genreFamily = genre)

    fun target(
        raw: Double = 0.85,
        corrected: Double = 0.8,
        optionCount: Int = 4,
        mixed: Boolean = false,
    ) = TargetOfToday(
        ComprehensionTarget(
            raw = raw,
            corrected = corrected,
            optionCount = optionCount,
            mixedOptionCounts = mixed,
        ),
    )

    /** Una celda con número: su ±, sus dos recuentos y su objetivo, que es lo que la define. */
    fun filledCell(
        wpm: Int = 435,
        mode: ModeFamily = ModeFamily.WORD_BY_WORD,
        genre: GenreFamily = GenreFamily.NARRATIVE,
        band: SustainableBand = SustainableBand.Of(20),
        inBucket: Int = 120,
    ) = GenreHeatCell.Filled(
        bucket = bucket(mode, genre),
        wpm = wpm,
        band = band,
        observations = FitObservations(inBucket = inBucket, window = 40),
        target = target(),
    )

    /**
     * Las dieciséis celdas de docs/10 §92b, en el orden de `dashboardBuckets`: las [filled] primeras llenas
     * y el resto vacías por el motivo que diga [why], al que se le pasa el índice **global** de la celda.
     */
    fun heatMap(
        filled: Int,
        why: (Int) -> EmptyCellReason,
    ): List<GenreHeatCell> {
        var index = 0
        return ModeFamily.entries.flatMap { mode ->
            GenreFamily.entries.map { genre ->
                val at = index++
                if (at < filled) {
                    filledCell(mode = mode, genre = genre)
                } else {
                    GenreHeatCell.Empty(bucket(mode, genre), why(at))
                }
            }
        }
    }

    fun sustainablePoint(
        wpm: Int,
        minutes: Long,
        band: SustainableBand = SustainableBand.Of(20),
    ) = SustainablePoint(at = AT.plusSeconds(minutes * SECONDS_PER_MINUTE), wpm = wpm, band = band)

    /**
     * Una lectura **medida**: el único tipo con números de resultado, y no se puede construir sin su
     * comprensión, que es lo que hace cumplir P1 sin acordarse de nada.
     */
    fun measured(
        comprehension: Double = 0.8,
        wpm: Double = 420.0,
        effective: Double = 310.0,
        requestedWpm: Int? = 450,
        mode: ReadingMode = ReadingMode.RSVP,
        probe: Boolean = false,
        backtracks: Int = 6,
        sessionId: String = "s1",
        plannedBy: SessionOrigin = SessionOrigin.FREE,
        minutes: Long = 0,
    ) = DashboardReading.Measured(
        context = ReadingContext(
            sessionId = sessionId,
            stepIndex = 0,
            at = AT.plusSeconds(minutes * SECONDS_PER_MINUTE),
            mode = mode,
            inColumns = false,
            genre = TextGenre.NARRATIVA_SENCILLA,
            bucket = bucket(),
            textId = "t1",
            segmentDifficulty = 0.42,
            difficultyFormulaId = "inflesz_v1",
            planKind = SessionPlanKind.READING,
            plannedBy = plannedBy,
            role = if (probe) SessionRole.PROBE else SessionRole.STANDARD,
            requestedWpm = requestedWpm,
            axisWpm = wpm,
            achievedWpm = wpm,
            backtrackCount = backtracks,
            wordsPresented = 500,
            activeMillis = 70_000,
            optionCount = 4,
            // una lectura con velocidad efectiva dice con qué fórmula se calculó, o no se puede promediar
            scoreFormulaId = ScoreFormula.CHANCE_CORRECTED,
        ),
        comprehensionRaw = comprehension,
        comprehensionCorrected = (comprehension - CHANCE) / (1 - CHANCE),
        effectiveWpm = effective,
        scoredItems = 6,
    )

    /**
     * Una tarjeta de ejercicio. El `init` de `DrillCard` exige que los recuentos cuadren —pasadas =
     * umbrales + fuera—, así que [leftOut] se suma a las pasadas en vez de escribirlas a mano.
     */
    fun drill(
        type: DrillType = DrillType.NUMBER_FLASH,
        unit: ParameterUnit = ParameterUnit.FRAMES,
        values: List<Double> = listOf(6.0, 5.0, 4.0),
        limitLast: Boolean = false,
        reading: List<EffectiveSpeedPoint> = emptyList(),
        leftOut: LeftOutPasses = LeftOutPasses(),
        powerSave: Int = 0,
    ): DrillCard {
        val thresholds = values.mapIndexed { index, value ->
            DrillThresholdPoint(
                at = AT.plusSeconds(index.toLong() * SECONDS_PER_DAY),
                value = value,
                unit = unit.name,
                isLimit = limitLast && index == values.lastIndex,
                atHardEnd = false,
            )
        }
        return DrillCard(
            type = type,
            level = 1,
            passes = thresholds.size + leftOut.total,
            thresholds = thresholds,
            reading = reading,
            trend = DashboardTrend.of(thresholds.filterNot { it.isLimit }.map { it.value }),
            leftOut = leftOut,
            passesWithPowerSave = powerSave,
            // el `init` de `DrillCard` no admite una segunda serie dibujada sin decir con qué fórmula se midió
            scoreFormulaId = ScoreFormula.CHANCE_CORRECTED.takeIf { reading.isNotEmpty() },
        )
    }

    fun retentionPoint(
        hours: Long,
        comprehension: Double,
        bucket: DelayBucket = DelayBucket.HOURS_24,
        late: Boolean = false,
    ) = RetentionPoint(
        group = RetentionGroup(bucket, late = late),
        effectiveDelay = Duration.ofHours(hours),
        comprehensionRaw = comprehension,
        sessionId = "s1",
        probeId = "p1",
    )

    /** Un censo con denominador: el tipo no admite uno de ceros, y eso es a propósito. */
    fun census(
        requested: Int = 4,
        answered: Int = 2,
        unscored: Int = 1,
        late: Int = 0,
        excluded: Int = 1,
        notified: Int? = null,
    ) = RetentionCensus(
        requested = requested,
        notified = notified,
        answered = answered,
        unscored = unscored,
        late = late,
        excludedFromAnalysis = excluded,
    )

    private const val CHANCE = 0.25
    private const val SECONDS_PER_MINUTE = 60L
    private const val SECONDS_PER_DAY = 86_400L
}
