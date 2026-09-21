package app.lectio.feature.stats

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.model.ReadingMode
import app.lectio.core.testing.LectioScreenshots
import com.github.takahirom.roborazzi.captureRoboImage
import java.time.Instant
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Las dos caras de las estadísticas: con medidas y sin ninguna. La segunda importa tanto como la
 * primera, porque es la que tiene que resistir la tentación de enseñar una media de WPM sola.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StatsScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    private fun row(
        id: String,
        wpm: Double,
        comprehension: Double?,
        excluded: Boolean = false,
        mode: ReadingMode = ReadingMode.RSVP,
    ) = SessionRow(
        id = id,
        title = "El suelo que baja",
        startedAt = Instant.parse("2026-09-20T09:00:00Z"),
        mode = mode,
        achievedWpm = wpm,
        comprehension = comprehension,
        effectiveWpm = comprehension?.let { wpm * ((it - 0.25) / 0.75) },
        excluded = excluded,
    )

    private fun capture(
        name: String,
        rows: List<SessionRow>,
    ) {
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                StatsScreen(
                    state = StatsUiState(loading = false, sessions = rows, summary = summaryOf(rows)),
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/$name.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    @Test
    fun conSesionesMedidasYUnaSinMedir() {
        capture(
            "stats_with_sessions",
            listOf(
                row("a", 420.0, 0.83),
                row("b", 260.0, 0.92, mode = ReadingMode.CONVENTIONAL),
                row("c", 760.0, null),
                row("d", 300.0, 0.75, excluded = true),
            ),
        )
    }

    @Test
    fun sinNingunaMedidaNoHayMediaDeVelocidadQueEnsenar() {
        capture("stats_nothing_measured", listOf(row("a", 760.0, null), row("b", 800.0, null)))
    }
}
