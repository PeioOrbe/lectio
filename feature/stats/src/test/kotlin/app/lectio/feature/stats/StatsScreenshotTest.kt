package app.lectio.feature.stats

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.model.DrillType
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.testing.LectioScreenshots
import app.lectio.engine.drills.staircase.Censoring
import app.lectio.engine.drills.staircase.ParameterUnit
import app.lectio.engine.metrics.ScoreFormula
import app.lectio.feature.stats.StatsFixtures.pass
import com.github.takahirom.roborazzi.captureRoboImage
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import java.time.Instant
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Las caras de las estadísticas: con medidas y sin ninguna, y desde la fase 6 con una sesión con plan
 * —cuyas lecturas cuentan cada una en su modo— y el apartado «Ejercicios», también con la letra al 200 %
 * (docs/07 §10). La de sin medidas importa tanto como las otras, porque es la que tiene que resistir la
 * tentación de enseñar una media de WPM sola.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StatsScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    /** Cuántos nodos dicen exactamente esto: 0 es «no aparece». */
    private fun nodes(text: String): Int = compose.onAllNodesWithText(text).fetchSemanticsNodes().size

    @Suppress("LongParameterList") // una fila con lo que cada captura cambia, cada cosa con su nombre
    private fun row(
        id: String,
        wpm: Double,
        comprehension: Double?,
        excluded: Boolean = false,
        mode: ReadingMode = ReadingMode.RSVP,
        inColumns: Boolean = false,
    ) = SessionRow(
        id = id,
        title = "El suelo que baja",
        startedAt = Instant.parse("2026-09-20T09:00:00Z"),
        mode = mode,
        achievedWpm = wpm,
        comprehension = comprehension,
        effectiveWpm = comprehension?.let { wpm * ((it - 0.25) / 0.75) },
        excluded = excluded,
        inColumns = inColumns,
    )

    /** Una sesión de un texto es una lectura: la suya, con la fórmula de por defecto si se midió. */
    private fun SessionRow.reading() = ReadingRow(
        mode = mode,
        achievedWpm = checkNotNull(achievedWpm),
        comprehension = comprehension,
        effectiveWpm = effectiveWpm,
        excluded = excluded,
        inColumns = inColumns,
        scoreFormulaId = if (comprehension == null) ScoreFormula.NONE else ScoreFormula.CHANCE_CORRECTED,
    )

    private fun capture(
        name: String,
        state: StatsUiState,
        fontScale: Float = 1f,
        scrolledTo: Int? = null,
    ) {
        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale * base.fontScale)) {
                LectioTheme(dynamicColor = false) {
                    StatsScreen(state = state, onIntent = {}, onBack = {})
                }
            }
        }
        compose.waitForIdle()
        scrolledTo?.let { compose.onNode(hasScrollToIndexAction()).performScrollToIndex(it) }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/$name.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    private fun capture(
        name: String,
        rows: List<SessionRow>,
    ) = capture(
        name,
        StatsUiState(
            loading = false,
            sessions = rows,
            summary = summaryOf(rows.map { it.reading() }, rows.size),
            tab = StatsTab.SESSIONS,
        ),
    )

    /**
     * Con la del modo 1 en una columna y la del texto continuo en dos: dos medias distintas y dos nombres
     * distintos, aunque las dos se guarden con el modo 1 (docs/10 §119c).
     */
    @Test
    fun conSesionesMedidasYUnaSinMedir() {
        capture(
            "stats_with_sessions",
            listOf(
                row("a", 420.0, 0.83),
                row("b", 260.0, 0.92, mode = ReadingMode.CONVENTIONAL),
                row("c", 760.0, null),
                row("d", 300.0, 0.75, excluded = true),
                row("e", 190.0, 0.88, mode = ReadingMode.CONVENTIONAL, inColumns = true),
            ),
        )
    }

    @Test
    fun sinNingunaMedidaNoHayMediaDeVelocidadQueEnsenar() {
        capture("stats_nothing_measured", listOf(row("a", 760.0, null), row("b", 800.0, null)))
    }

    /**
     * El panel con sus seis secciones **sin leer todavía**: las dos pestañas, la línea que dice que se está
     * leyendo —una sola, no seis— y «Lo que este panel no hace» (docs/07 §8.3), que es la parte de la
     * pantalla que no depende de ningún dato.
     *
     * Ninguna sección está leída a propósito, y no por comodidad: es el estado en el que el panel no puede
     * dibujar nada **y no puede decir que no haya nada**, que es el error simétrico que G315 vigila. Las
     * caras con datos las fijan las capturas del gráfico y de las tarjetas, que son de sus módulos.
     */
    @Test
    fun elPanelSinLeerDiceQueSeEstaLeyendoYLoQueNoHace() {
        capture("stats_dashboard_loading", StatsUiState(loading = false, dashboard = DashboardUiState()))
    }

    @Test
    @Config(qualifiers = "es-rES-w411dp-h1900dp-normal-long-notround-any-420dpi-keyshidden-nonav")
    fun conUnaSesionCompletaYLosEjercicios() {
        capture("stats_with_steps", withSteps())
    }

    @Test
    @Config(qualifiers = "es-rES-w411dp-h1900dp-normal-long-notround-any-420dpi-keyshidden-nonav")
    fun conUnaSesionCompletaYLosEjerciciosConLetraGrande() {
        capture("stats_with_steps_large_font", withSteps(), fontScale = LARGE_FONT_SCALE)
    }

    /** Lo de debajo de las medias con la letra al 200 %: los ejercicios y las filas de las sesiones con plan. */
    @Test
    @Config(qualifiers = "es-rES-w411dp-h1900dp-normal-long-notround-any-420dpi-keyshidden-nonav")
    fun losEjerciciosYLasSesionesConPlanConLetraGrande() {
        capture("stats_with_steps_large_font_drills", withSteps(), fontScale = LARGE_FONT_SCALE, scrolledTo = 1)
    }

    /**
     * Una **línea base** cerrada: lee dos textos y ninguno resume la sesión (docs/07 §6.2),
     * así que su fila no enseña ni un «0 WPM» que parezca una medida y dice por qué —y no que se cerrara
     * antes de un texto del nivel, que la línea base no tiene—.
     */
    @Test
    fun laLineaBaseNoTieneUnaLecturaQueLaResuma() {
        // Por el mapeo de verdad: el modo es el de su primera lectura, el modo 1, y no el `ADAPTIVE` de la fila
        val session = StatsFixtures.session("b", kind = SessionPlanKind.BASELINE, wpm = 0.0, comprehension = null)
        val row = sessionRowOf(session, StatsFixtures.baselineSteps("b"), mapOf("base-1" to "El suelo que baja"))
        capture(
            "stats_baseline_row",
            StatsUiState(
                loading = false,
                sessions = listOf(row),
                summary = summaryOf(readings = emptyList(), sessions = 1, hasPlans = true),
                tab = StatsTab.SESSIONS,
            ),
        )
    }

    /**
     * Las filas que no son ni una lectura de un texto ni una completa o una corta: un **experimento** medido,
     * con los números de su única lectura (docs/08 §3) y sin la nota del texto del nivel, que no tiene; una
     * **ronda de transferencia**, sin números y con su propia frase, que no dice qué prueba es cada una
     * (docs/10 §134c); y una lectura de un texto que **no presentó ninguna palabra**, sin un «WPM real 0» que
     * parezca una medida (docs/00 P1). Antes las dos primeras decían «se cerró antes del texto del nivel».
     */
    @Test
    @Config(qualifiers = "es-rES-w411dp-h1300dp-normal-long-notround-any-420dpi-keyshidden-nonav")
    fun elExperimentoLaTransferenciaYUnaLecturaVaciaDicenCadaUnaLoSuyo() {
        val experiment = StatsFixtures.session("e", kind = SessionPlanKind.EXPERIMENT, wpm = 0.0, comprehension = null)
        val transfer = StatsFixtures.session("t", kind = SessionPlanKind.TRANSFER, wpm = 0.0, comprehension = null)
        val empty = StatsFixtures.session("z", wpm = 0.0, comprehension = null, words = 0)
        val steps = mapOf("e" to StatsFixtures.experimentSteps("e"), "t" to StatsFixtures.transferSteps("t"))
        val titles = mapOf("exp-1" to "El suelo que baja", "t-z" to "Cartas desde el faro")
        val sessions = listOf(experiment, transfer, empty)
        capture(
            "stats_plan_rows",
            StatsUiState(
                loading = false,
                sessions = sessions.map { sessionRowOf(it, steps[it.id].orEmpty(), titles) },
                summary = summaryOf(
                    readings = sessions.flatMap { readingsOf(it, steps[it.id].orEmpty()) },
                    sessions = sessions.size,
                    hasPlans = true,
                ),
                tab = StatsTab.SESSIONS,
            ),
        )

        // La captura enseña cómo queda; esto prueba lo que dice cada fila. La lectura vacía es la última: si su
        // frase está, las tres filas están compuestas y las ausencias de abajo significan algo.
        withClue("la transferencia dice su propia frase, y la lectura vacía la suya") {
            compose.onNodeWithText(context.getString(R.string.stats_transfer_row)).assertExists()
            compose.onNodeWithText(context.getString(R.string.stats_row_not_read)).assertExists()
        }
        withClue("ninguna habla de un texto del nivel, que ninguna de las tres tiene") {
            nodes(context.getString(R.string.stats_plan_row_note)) shouldBe 0
            nodes(context.getString(R.string.stats_plan_row_not_read)) shouldBe 0
        }
        compose.onNodeWithText("3 lecturas en 3 sesiones; 3 con la comprensión medida").assertExists()
    }

    /**
     * Los dos recuentos de la cabecera con su plural (B4): con una lectura en una sesión, «1 lectura en 1
     * sesión», y no «1 lecturas en 1 sesiones».
     */
    @Test
    fun unaLecturaEnUnaSesionVaEnSingular() {
        val rows = listOf(row("a", 420.0, 0.83))
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                StatsScreen(
                    state = StatsUiState(
                        loading = false,
                        sessions = rows,
                        summary = summaryOf(rows.map { it.reading() }, rows.size),
                        tab = StatsTab.SESSIONS,
                    ),
                    onIntent = {},
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("1 lectura en 1 sesión; 1 con la comprensión medida").assertExists()
    }

    /**
     * Una completa con su par, sus grupos sin preguntas y el texto del nivel, una lectura libre del RSVP y
     * una corta abandonada antes de su texto del nivel; el campo visual con cinco umbrales (y su tendencia)
     * y el último contra el tope, y las columnas con dos, en ms por salto.
     */
    private fun withSteps(): StatsUiState {
        val plan = StatsFixtures.session("p", kind = SessionPlanKind.FULL, wpm = 298.0)
        val free = StatsFixtures.session("a", wpm = 420.0, comprehension = 0.9)
        val abandoned = StatsFixtures.session(
            "s",
            kind = SessionPlanKind.SHORT,
            wpm = 0.0,
            comprehension = null,
            excluded = true,
        )
        val steps = mapOf("p" to StatsFixtures.fullSteps("p"), "s" to StatsFixtures.shortAbandonedSteps("s"))
        val titles = mapOf("level" to "El suelo que baja", "t-a" to "Cartas desde el faro")
        val sessions = listOf(free, plan, abandoned)
        val field = (1..5).map { pass(DrillType.VISUAL_FIELD, 3.0 + it / 5.0, it.toLong()) } +
            pass(DrillType.VISUAL_FIELD, 5.5, 6, censoring = Censoring.AT_CEILING)
        val columns = listOf(
            pass(DrillType.COLUMN_SWITCH, 16.0, 1, unit = ParameterUnit.FRAMES, millis = 266.7),
            pass(DrillType.COLUMN_SWITCH, 14.0, 2, unit = ParameterUnit.FRAMES, millis = 233.3),
        )
        return StatsUiState(
            loading = false,
            sessions = sessions.map { sessionRowOf(it, steps[it.id].orEmpty(), titles) },
            summary = summaryOf(
                readings = sessions.flatMap { readingsOf(it, steps[it.id].orEmpty()) },
                sessions = sessions.size,
                hasPlans = true,
            ),
            drills = drillStatsOf(mapOf(DrillType.VISUAL_FIELD to field, DrillType.COLUMN_SWITCH to columns)),
            tab = StatsTab.SESSIONS,
        )
    }
}

/** El tamaño de letra grande de Android (200 %), el mayor que ofrece el sistema sin accesibilidad. */
private const val LARGE_FONT_SCALE = 2f
