package app.lectio.feature.strength

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.StrengthExercise
import app.lectio.engine.strength.DayBest
import app.lectio.engine.strength.StrengthPanel
import app.lectio.engine.strength.Tonnage
import java.time.ZoneOffset
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * El panel de la fuerza (capa E, G825; maqueta «Panel A»), en la tableta: la sentadilla de la maqueta, con su tonelaje
 * incompleto rayado y el 1RM estimado en el color de 🟦; las dominadas, con un día sin carga y una mejor serie con la
 * que Epley no estima; **lo que hay hoy**, sin ninguna sesión definitiva y con tres provisionales, que solo dan
 * «incompleto»; sin ninguna sesión; y con la letra al 200 %.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = TABLET)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StrengthPanelScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun laSentadillaDeLaMaqueta() {
        capture("panel_squat", full(), StrengthExercise.SQUAT)
    }

    @Test
    fun lasDominadasConUnDiaSinCargaYSinEstimar() {
        capture("panel_pull_ups", full(), StrengthExercise.PULL_UP)
    }

    @Test
    fun sinNingunaSesionDefinitiva() {
        capture("panel_no_definitive", provisionalOnlyPanel(), StrengthExercise.SQUAT)
    }

    /**
     * Tres días de dominadas en sesiones definitivas y ninguno con una serie que se pueda comparar: sin gráfico, sin
     * «ninguna sesión definitiva», y la frase de los días sin punto (L2-7, L2-1).
     */
    @Test
    fun diasDefinitivosSinNingunaSerieQueComparar() {
        val pullUps = emptyPanel(StrengthExercise.PULL_UP).copy(
            bestByDay = PANEL_DAYS.takeLast(3).map { DayBest(it, best = null) },
            tonnageBySession = PANEL_DAYS.takeLast(3).map { tonnage(it, Tonnage.Incomplete(missingSets = 2), true) },
        )
        capture("panel_no_comparable_day", panel(definitive = 3, pullUps = pullUps), StrengthExercise.PULL_UP)
    }

    @Test
    fun sinNingunaSesion() {
        capture("panel_empty", panel(definitive = 0), StrengthExercise.BENCH_PRESS)
    }

    @Test
    fun conLetraGrande() {
        capture("panel_large_font", full(), StrengthExercise.SQUAT, fontScale = LARGE_FONT_SCALE)
    }

    private fun full() = panel(definitive = 8, squat = squatPanel(), pullUps = pullUpPanel())

    private fun capture(
        name: String,
        panel: StrengthPanel,
        exercise: StrengthExercise,
        fontScale: Float = 1f,
    ) {
        val content = PanelContent.Ready(
            panel = panel,
            fromDate = panel.from.atZone(ZoneOffset.UTC).toLocalDate(),
            untilDate = panel.until.atZone(ZoneOffset.UTC).toLocalDate(),
        )
        val state = StrengthPanelUiState(content = content, chosen = exercise)
        compose.captureStrength(name, fontScale) { StrengthPanelScreen(state = state, onIntent = {}) }
    }
}
