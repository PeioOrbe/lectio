package app.lectio.feature.strength

import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.model.StrengthExercise
import app.lectio.engine.strength.DayBest
import java.time.ZoneOffset
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * **«Ninguna sesión definitiva» solo cuando no la hay** (L2-7). Con días de sesiones definitivas y ninguno con una
 * serie que se pueda comparar —dominadas sin peso corporal en plazo, cargas sin medir, reps sin confirmar—, la tarjeta
 * de la mejor serie decía que no había ninguna definitiva y, debajo, cuántos días no tenían punto: lo primero era
 * falso.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = TABLET)
class StrengthPanelScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun conDiasDefinitivosSinPuntoNoDiceQueNoHayNingunaDefinitiva() {
        val days = PANEL_DAYS.takeLast(3)
        val pullUps = emptyPanel(StrengthExercise.PULL_UP).copy(bestByDay = days.map { DayBest(it, best = null) })
        val panel = panel(definitive = 3, pullUps = pullUps)
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                StrengthPanelScreen(
                    state = StrengthPanelUiState(
                        content = PanelContent.Ready(
                            panel = panel,
                            fromDate = panel.from.atZone(ZoneOffset.UTC).toLocalDate(),
                            untilDate = panel.until.atZone(ZoneOffset.UTC).toLocalDate(),
                        ),
                        chosen = StrengthExercise.PULL_UP,
                    ),
                    onIntent = {},
                )
            }
        }
        compose.waitForIdle()

        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = context.getString(R.string.strength_exercise_pull_up).lowercase()
        compose.onNodeWithText(context.getString(R.string.strength_panel_best_empty, name)).assertDoesNotExist()
        compose.onNodeWithText(
            context.resources.getQuantityString(R.plurals.strength_panel_best_unknown_days, 3, 3, name),
        ).assertExists()
    }
}
