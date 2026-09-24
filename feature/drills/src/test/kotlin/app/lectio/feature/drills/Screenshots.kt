package app.lectio.feature.drills

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.model.DrillType
import app.lectio.core.testing.LectioScreenshots
import app.lectio.engine.drills.DrillConfig
import app.lectio.engine.drills.DrillPass
import app.lectio.engine.drills.DrillTrial
import app.lectio.engine.drills.field.FieldGeometry
import app.lectio.feature.drills.run.CompiledTrial
import app.lectio.feature.drills.run.DrillStimulusStyle
import app.lectio.feature.drills.run.TrialCompiler
import app.lectio.feature.drills.run.TrialLayout
import app.lectio.feature.drills.run.trialLayout
import com.github.takahirom.roborazzi.captureRoboImage

/**
 * Lo que comparten las capturas de los ejercicios (docs/10 §156b): la pantalla de 411 × 891 dp a 420 ppp de
 * todas las del proyecto, las opciones de comparación comunes y la letra del sistema al 200 % para las
 * pantallas que no presentan (docs/07 §10), emulada con la densidad como en la biblioteca.
 */
object Screenshots {
    const val QUALIFIERS = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav"

    /** El tamaño de letra grande de Android (200 %), el mayor que ofrece el sistema sin accesibilidad. */
    const val LARGE_FONT_SCALE = 2f

    private const val WIDTH_DP = 411f
    private const val HEIGHT_DP = 891f
    private const val DPI = 420.0

    /** Captura [content] como `name.png`; [before] es lo que se hace antes, como desplazar una lista. */
    fun ComposeContentTestRule.capture(
        name: String,
        fontScale: Float = 1f,
        before: ComposeContentTestRule.() -> Unit = {},
        content: @Composable () -> Unit,
    ) {
        setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale * base.fontScale)) {
                LectioTheme(dynamicColor = false) { content() }
            }
        }
        waitForIdle()
        before()
        waitForIdle()
        onRoot().captureRoboImage("src/test/screenshots/$name.png", roborazziOptions = LectioScreenshots.options)
    }

    /** La superficie de un ensayo en esta pantalla, como la coloca la ruta. */
    fun layout(density: Density): TrialLayout =
        trialLayout(IntSize((WIDTH_DP * density.density).toInt(), (HEIGHT_DP * density.density).toInt()), density)

    /** La geometría del campo visual de esta pantalla a 35 cm: 420 ppp y el ancho de la «m» de 20 sp. */
    fun geometry(density: Float): FieldGeometry = FieldGeometry(
        pxPerMm = FieldGeometry.pxPerMmFromDpi(DPI),
        eyeDistanceCm = 35.0,
        widthPx = (WIDTH_DP * density).toInt(),
        marginPx = (MARGIN_DP * density).toInt(),
        charWidthPx = M_WIDTH_DP * density,
    )

    /** El primer ensayo de una pasada de [type] en [level] con una semilla fija, en esta pantalla. */
    fun firstTrial(
        type: DrillType,
        level: Int = 1,
        density: Float,
        seed: Long = 20_260_923L,
    ): DrillTrial {
        val pass = DrillPass(DrillConfig.defaultFor(type, level, geometry(density)), seed, DrillFixtures.WORDS, FRAME)
        return checkNotNull(pass.nextTrial())
    }

    /** [trial] medido y colocado como lo hace la ruta, en esta pantalla y con la densidad de la composición. */
    @Composable
    fun compiled(trial: DrillTrial): CompiledTrial {
        val measurer = rememberTextMeasurer(cacheSize = 0)
        val density = LocalDensity.current
        return remember(trial) { TrialCompiler(measurer, DrillStimulusStyle, layout(density)).compile(trial) }
    }

    private const val FRAME = 16_666_666L
    private const val MARGIN_DP = 16
    private const val M_WIDTH_DP = 16.8
}
