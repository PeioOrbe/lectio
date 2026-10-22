package app.lectio.feature.stats

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.DrillType
import app.lectio.core.model.ReadingMode
import app.lectio.core.testing.LectioScreenshots
import app.lectio.domain.BacktrackCard
import app.lectio.domain.BacktrackPoint
import app.lectio.domain.DashboardTrend
import app.lectio.domain.DrillCard
import app.lectio.domain.EffectiveSpeedPoint
import app.lectio.domain.EmptyCellReason
import app.lectio.domain.FatiguePoint
import app.lectio.domain.FatigueVsSpeedCard
import app.lectio.domain.LeftOutPasses
import app.lectio.domain.LeftOutReadings
import app.lectio.domain.ModeComparisonCard
import app.lectio.domain.ModeRow
import app.lectio.domain.ReadingCards
import app.lectio.domain.RetentionCard
import app.lectio.domain.RetentionWindowSeries
import app.lectio.domain.SustainableBand
import app.lectio.domain.SustainableSeriesCard
import app.lectio.domain.TransferCard
import app.lectio.domain.TransferPoint
import app.lectio.domain.VolumeCard
import app.lectio.engine.drills.staircase.ParameterUnit
import app.lectio.engine.metrics.RetentionGroup
import app.lectio.engine.metrics.ScoreFormula
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Las caras de las tarjetas de docs/07 §8.2, cada una en la suya: con datos y en el estado que más importa
 * que se vea, el de **no poder medir**. Una captura es lo único que enseña que un sector relleno se lee sin
 * color y que una celda vacía se queda vacía.
 *
 * La de retención va también con la letra al 200 % (docs/07 §10): es la tarjeta con más texto por línea, y
 * es donde una frase de las que P1 exige se partiría mal antes que en ninguna otra.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h1900dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CardScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    private fun capture(
        name: String,
        fontScale: Float = 1f,
        content: @Composable () -> Unit,
    ) {
        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale * base.fontScale)) {
                LectioTheme(dynamicColor = false) {
                    Surface { Box(Modifier.padding(16.dp)) { content() } }
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/$name.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    /** La serie con su ±, su objetivo en las dos escalas y dos puntos sin banda, que no son un ± 0. */
    @Test
    fun laVelocidadSostenible() {
        val card = sustainable()
        capture("card_sustainable_series") { CardSustainableSeries(card = card) }
    }

    /** Tres celdas con número y trece vacías, cada una con su motivo: el estado real de una instalación. */
    @Test
    fun elMapaDeCalorPorGenero() {
        val reasons = EmptyCellReason.entries
        capture("card_genre_heat_map") {
            CardGenreHeatMap(cells = CardFixtures.heatMap(filled = 3) { reasons[it % reasons.size] })
        }
    }

    /** Cuatro barras, una sin media, con la banda de dificultad y lo que queda fuera. */
    @Test
    fun laComparacionDeModos() {
        val card = modes()
        capture("card_mode_comparison") { CardModeComparison(card = card) }
    }

    /** Las dos dispersiones de fatiga, con la comprensión en el punto y un sondeo marcado. */
    @Test
    fun laFatigaFrenteALaVelocidad() {
        val card = fatigue()
        capture("card_fatigue_vs_speed") { CardFatigueVsSpeed(card = card) }
    }

    /** Los retrocesos contra el WPM **pedido**, con la comprensión en el punto. */
    @Test
    fun losRetrocesos() {
        val card = backtracks()
        capture("card_backtracks") { CardBacktracks(card = card) }
    }

    /** La transferencia con su línea base marcada y la nota obligatoria de un solo usuario. */
    @Test
    fun laTransferencia() {
        val card = transfer()
        capture("card_transfer") { CardTransfer(card = card) }
    }

    /** Los recuentos del perfil, sin ningún WPM y sin racha. */
    @Test
    fun elVolumen() {
        val card = VolumeCard.Totals(sessions = 23, activeMillis = 7_845_000, words = 138_402)
        capture("card_volume") { CardVolume(card = card) }
    }

    /** Sin fila de perfil: la cara que no puede enseñar tres ceros. */
    @Test
    fun elVolumenSinPerfil() {
        capture("card_volume_no_profile") { CardVolume(card = VolumeCard.NoProfile) }
    }

    /**
     * Un ejercicio de exposiciones: cinco umbrales en fotogramas —que aquí no se escriben en milisegundos y
     * la tarjeta dice por qué—, el último contra el extremo de la rejilla y dibujado hueco, y la segunda
     * serie con las lecturas del periodo.
     */
    @Test
    fun unEjercicioConSusDosSeries() {
        val card = drill()
        capture("card_drill") { CardDrill(card = card) }
    }

    /** Las cuatro ventanas de la retención, una de cada clase: la que mide, la que no puede y la no pedida. */
    @Test
    fun laRetencionConSusCuatroVentanas() {
        capture("card_retention") { CardRetention(card = retention()) }
    }

    /** La misma, con la letra al 200 %: es la tarjeta con más texto del panel (docs/07 §10). */
    @Test
    fun laRetencionConLetraGrande() {
        capture("card_retention_large_font", fontScale = CARD_LARGE_FONT_SCALE) { CardRetention(card = retention()) }
    }

    /**
     * El panel entero en la tableta (G900): el gráfico, la sostenible, el mapa y la retención a lo ancho, y las
     * cuatro tarjetas de las lecturas y las de los ejercicios de dos en dos, cada una entera con su comprensión.
     */
    @Test
    @Config(qualifiers = TABLET_TALL)
    fun elPanelEnLaTableta() {
        val reasons = EmptyCellReason.entries
        val dashboard = DashboardUiState(
            chart = DashboardSection.Ready(ComprehensionChartFixtures.chart()),
            sustainable = DashboardSection.Ready(sustainable()),
            heatMap = DashboardSection.Ready(CardFixtures.heatMap(filled = 3) { reasons[it % reasons.size] }),
            cards = DashboardSection.Ready(
                ReadingCards(
                    modes = modes(),
                    fatigue = fatigue(),
                    transfer = transfer(),
                    backtracks = backtracks(),
                    volume = VolumeCard.Totals(sessions = 23, activeMillis = 7_845_000, words = 138_402),
                ),
            ),
            drills = DashboardSection.Ready(listOf(drill(), drill())),
            retention = DashboardSection.Ready(retention()),
        )
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                StatsScreen(state = StatsUiState(loading = false, dashboard = dashboard), onIntent = {}, onBack = {})
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/stats_dashboard_tablet.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    private fun sustainable(): SustainableSeriesCard.Series = SustainableSeriesCard.Series(
        bucket = CardFixtures.bucket(),
        points = listOf(
            CardFixtures.sustainablePoint(wpm = 360, minutes = 0, band = SustainableBand.Unknown),
            CardFixtures.sustainablePoint(wpm = 385, minutes = 60),
            CardFixtures.sustainablePoint(wpm = 372, minutes = 120),
            CardFixtures.sustainablePoint(wpm = 410, minutes = 180),
            CardFixtures.sustainablePoint(wpm = 435, minutes = 240),
        ),
        target = CardFixtures.target(),
        trend = DashboardTrend.of(listOf(360.0, 385.0, 372.0, 410.0, 435.0)),
    )

    private fun modes(): ModeComparisonCard = ModeComparisonCard(
        rows = listOf(
            ModeRow(ReadingMode.CONVENTIONAL, false, 248.0, 0.88, 6),
            ModeRow(ReadingMode.CONVENTIONAL, true, 190.0, 0.81, 2),
            ModeRow(ReadingMode.RSVP, false, 312.0, 0.79, 9),
            ModeRow(ReadingMode.RSVP_ORP, false, null, null, 1),
        ),
        band = 0.4..0.5,
        difficultyFormulaId = "inflesz_v1",
        outsideBand = 4,
        withoutSegmentDifficulty = 2,
        probes = 3,
        scoreFormulaId = ScoreFormula.CHANCE_CORRECTED,
        otherScoreFormula = 2,
        leftOut = LeftOutReadings(notMeasured = 5, excludedFromAnalysis = 1, inCount = 4),
    )

    private fun fatigue(): FatigueVsSpeedCard = FatigueVsSpeedCard(
        points = listOf(
            FatiguePoint(CardFixtures.measured(comprehension = 0.9, wpm = 300.0), 2, 3, 1),
            FatiguePoint(CardFixtures.measured(comprehension = 0.8, wpm = 420.0, sessionId = "s2"), 4, 5, 2),
            FatiguePoint(CardFixtures.measured(comprehension = 0.55, wpm = 520.0, sessionId = "s2"), 4, 5, 2),
            FatiguePoint(
                CardFixtures.measured(comprehension = 0.4, wpm = 610.0, probe = true, sessionId = "s3"),
                7,
                8,
                1,
            ),
        ),
        withoutReport = 3,
        leftOut = LeftOutReadings(notMeasured = 2, inCount = 2),
    )

    private fun backtracks(): BacktrackCard = BacktrackCard(
        points = listOf(
            BacktrackPoint(CardFixtures.measured(comprehension = 0.9), 300, 0.4),
            BacktrackPoint(CardFixtures.measured(comprehension = 0.82), 400, 1.2),
            BacktrackPoint(CardFixtures.measured(comprehension = 0.6, probe = true), 520, 2.8),
        ),
        withoutRequestedWpm = 1,
        modesWithoutBacktracks = 4,
        leftOut = LeftOutReadings(notMeasured = 3),
    )

    private fun transfer(): TransferCard = TransferCard(
        points = listOf(
            TransferPoint(CardFixtures.measured(effective = 210.0), trainingSessionsBefore = 0, isBaseline = true),
            TransferPoint(CardFixtures.measured(effective = 236.0, minutes = 600), 8, false),
            TransferPoint(CardFixtures.measured(effective = 244.0, minutes = 1200), 17, false),
        ),
        scoreFormulaId = ScoreFormula.CHANCE_CORRECTED,
        leftOut = LeftOutReadings(notMeasured = 1),
    )

    private fun drill(): DrillCard = CardFixtures.drill(
        type = DrillType.NUMBER_FLASH,
        unit = ParameterUnit.FRAMES,
        values = listOf(9.0, 8.0, 7.0, 6.0, 5.0, 4.0),
        limitLast = true,
        reading = listOf(
            EffectiveSpeedPoint(CardFixtures.AT.plusSeconds(3_600), 290.0, 0.82),
            EffectiveSpeedPoint(CardFixtures.AT.plusSeconds(180_000), 305.0, 0.85),
            EffectiveSpeedPoint(CardFixtures.AT.plusSeconds(360_000), 318.0, 0.86),
        ),
        leftOut = LeftOutPasses(timingNotValid = 2, otherLevel = 1),
        powerSave = 1,
    )

    private fun retention() = RetentionCard(
        windows = listOf(
            RetentionWindowSeries.Measurable(
                group = RetentionGroup(DelayBucket.IMMEDIATE, late = false),
                points = listOf(
                    CardFixtures.retentionPoint(0, 0.86, DelayBucket.IMMEDIATE),
                    CardFixtures.retentionPoint(0, 0.75, DelayBucket.IMMEDIATE),
                ),
                census = CardFixtures.census(requested = 5, answered = 3, unscored = 1, excluded = 1),
            ),
            RetentionWindowSeries.BelowFloor(
                group = RetentionGroup(DelayBucket.MIN_10, late = false),
                census = CardFixtures.census(requested = 2, answered = 2, unscored = 0, excluded = 0),
                mostItemsPossible = 3,
            ),
            RetentionWindowSeries.Measurable(
                group = RetentionGroup(DelayBucket.HOURS_24, late = false),
                points = listOf(CardFixtures.retentionPoint(26, 0.62)),
                census = CardFixtures.census(requested = 3, answered = 1, unscored = 0, notified = 1),
            ),
            RetentionWindowSeries.Measurable(
                group = RetentionGroup(DelayBucket.HOURS_24, late = true),
                points = listOf(CardFixtures.retentionPoint(40, 0.5, late = true)),
                census = CardFixtures.census(requested = 3, answered = 1, unscored = 0, late = 1, notified = 1),
            ),
            RetentionWindowSeries.NeverAsked(
                group = RetentionGroup(DelayBucket.DAYS_7, late = false),
                elapsedWithoutNotice = 2,
            ),
        ),
    )
}

/** El tamaño de letra grande de Android (200 %), el mayor que ofrece el sistema sin accesibilidad. */
private const val CARD_LARGE_FONT_SCALE = 2f

/** La tableta en vertical, alargada para que quepa el panel entero. */
private const val TABLET_TALL = "es-rES-w900dp-h4200dp-xlarge-long-notround-port-xhdpi-keyshidden-nonav"
