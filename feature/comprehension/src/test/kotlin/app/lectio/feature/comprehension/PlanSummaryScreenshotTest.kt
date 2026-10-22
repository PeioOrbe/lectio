package app.lectio.feature.comprehension

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.model.BlockKind
import app.lectio.core.model.DrillType
import app.lectio.core.model.FatigueReportRecord
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.testing.LectioScreenshots
import com.github.takahirom.roborazzi.captureRoboImage
import java.time.Instant
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * El resumen de una sesión con plan (docs/07 §7.4): la completa —con el par en recuentos, el campo
 * visual contra su tope, la retención a los once minutos y un «Qué cambia» por bucket—, también con la
 * letra al 200 % (docs/07 §10), y la corta. La pantalla rueda; la ventana es alta para que la captura
 * la enseñe entera y no solo lo que cabe en un móvil.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h2200dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlanSummaryScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    private fun capture(
        name: String,
        state: AdjustmentUiState,
        fontScale: Float = 1f,
    ) {
        compose.setContent {
            WithFontScale(fontScale) {
                LectioTheme(dynamicColor = false) {
                    AdjustmentScreen(state = state, onIntent = {}, onDone = {})
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/$name.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    private val level = LevelStatus(
        levelId = 3, qualifying = 2, needed = 3, minComprehensionRaw = 0.85, distinctGenres = 1, genresNeeded = 1,
        transferMissing = false, unlockedLevelId = null, demotion = null,
    )

    private fun full(): AdjustmentUiState.PlanReady = planReadyStateOf(
        PlanFixtures.fullSources().copy(fatigue = FatigueReportRecord("s", 3, 5, 6, 7, 2, null, Instant.EPOCH, 30)),
    ).copy(level = level)

    @Test
    fun laCompletaConElParElCampoVisualCensuradoYLaRetencion() {
        capture("adjustment_plan_full", full())
    }

    /** La misma en la tableta (G897): el contenido centrado, sin estirarse a lo ancho. */
    @Test
    @Config(qualifiers = TABLET_TALL)
    fun laCompletaConElParElCampoVisualCensuradoYLaRetencionEnLaTableta() {
        capture("adjustment_plan_full_tablet", full())
    }

    @Test
    fun laCompletaConLetraGrande() {
        capture("adjustment_plan_full_large_font", full(), fontScale = LARGE_FONT_SCALE)
    }

    @Test
    fun laCortaSinParNiRetencionYConDosEscalasDeFatiga() {
        val steps = listOf(
            PlanFixtures.warmup(skipped = false),
            PlanFixtures.drill(1, DrillType.COLUMN_SWITCH),
            PlanFixtures.reading(
                2,
                BlockKind.REAL_TEXT,
                ReadingMode.GUIDED_FIXATIONS,
                textId = "level",
                wpm = 300.0,
                comprehension = 0.75,
                forLevel = true,
            ),
            PlanFixtures.questions(3, about = 2, count = 4),
        )
        val sources = PlanFixtures.fullSources(
            steps = steps,
            session = PlanFixtures.session(kind = SessionPlanKind.SHORT),
            immediate = mapOf(2 to PlanFixtures.scoring(3, 4)),
            retention = emptyList(),
            drills = listOf(PlanFixtures.columns(1)),
        )
        val outcome = sources.outcome.copy(adjustments = sources.outcome.adjustments.drop(1))
        val state = planReadyStateOf(
            sources.copy(
                outcome = outcome,
                fatigue = FatigueReportRecord("s", 8, 4, null, null, null, null, Instant.EPOCH, 30),
            ),
        ).copy(level = level)
        capture("adjustment_plan_short", state)
    }
}

/** La tableta en vertical, alargada: la de las capturas de la biblioteca. */
private const val TABLET_TALL = "es-rES-w900dp-h2400dp-xlarge-long-notround-port-xhdpi-keyshidden-nonav"
