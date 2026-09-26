package app.lectio.feature.stats

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.model.ReadingMode
import app.lectio.core.testing.LectioScreenshots
import app.lectio.domain.BucketCurve
import app.lectio.domain.ComprehensionChart
import app.lectio.domain.LeftOutReadings
import app.lectio.feature.stats.ComprehensionChartFixtures.bucket
import app.lectio.feature.stats.ComprehensionChartFixtures.chart
import app.lectio.feature.stats.ComprehensionChartFixtures.curve
import app.lectio.feature.stats.ComprehensionChartFixtures.options
import app.lectio.feature.stats.ComprehensionChartFixtures.reading
import app.lectio.feature.stats.ComprehensionChartFixtures.target
import app.lectio.feature.stats.ComprehensionChartFixtures.unreachableCurve
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Las caras del gráfico de docs/07 §8.1. Las cuatro que no son «todo bien» importan más que la primera,
 * porque son las que tienen que resistir la tentación de dibujar algo:
 *
 * - **con pocas observaciones**: los puntos y su recuento, sin curva, sin banda y sin sostenible;
 * - **con el objetivo inalcanzable**: ningún número de velocidad, y de paso el caso sin banda;
 * - **sin ninguna lectura dibujable**: ni ejes vacíos, que parecerían una medida plana;
 * - **con la letra al 200 %** (docs/07 §10): el dibujo se estrecha, no se parte.
 *
 * La captura es la única prueba de que el dibujo se ve: lo que dice cada caso lo fija
 * `ComprehensionChartScaleTest`, y la geometría de las formas no se puede afirmar sin mirarla.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h1400dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComprehensionChartScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    private fun capture(
        name: String,
        chart: ComprehensionChart,
        previousObservations: Int? = null,
        fontScale: Float = 1f,
    ) {
        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale * base.fontScale)) {
                LectioTheme(dynamicColor = false) {
                    Surface(Modifier.fillMaxSize()) {
                        Column(Modifier.padding(16.dp)) {
                            ComprehensionChartSection(
                                chart = chart,
                                previousObservations = previousObservations,
                                onSelectBucket = {},
                                onShowPreviousCurve = {},
                            )
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/$name.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    /** La cara de §8.1: nube con los dos modos del grupo, curva con banda, objetivo en las dos escalas. */
    @Test
    fun conNubeCurvaBandaYObjetivo() {
        capture("stats_chart_full", chart())
    }

    /** La curva de hace 20 observaciones superpuesta, para ver el desplazamiento; la de entonces, peor. */
    @Test
    fun conLaCurvaDeAntesSuperpuesta() {
        capture(
            "stats_chart_previous_curve",
            chart(previous = curve(shiftWpm = -70.0)),
            previousObservations = PREVIOUS_OBSERVATIONS,
        )
    }

    /**
     * Un grupo flaco: cuatro puntos y ninguna curva. No hay banda, no hay sostenible y se dice cuántas
     * observaciones faltan, con el umbral que pone la curva y no el de las tendencias (docs/07 §8.1).
     */
    @Test
    fun conMenosObservacionesDeLasQueLaCurvaNecesita() {
        capture(
            "stats_chart_few_observations",
            chart(
                curve = BucketCurve.NotEnoughObservations(observations = 4, needed = 8),
                cloud = listOf(
                    reading(340.0, 0.86, ReadingMode.RSVP),
                    reading(400.0, 0.82),
                    reading(460.0, 0.77, ReadingMode.RSVP),
                    reading(520.0, 0.7),
                ),
            ),
        )
    }

    /** El objetivo por encima de la asíntota: ninguna velocidad lo alcanza, y no se enseña ningún número. */
    @Test
    fun conElObjetivoInalcanzable() {
        capture("stats_chart_unreachable", chart(curve = unreachableCurve()))
    }

    /**
     * Sin ninguna lectura dibujable: no se dibujan los ejes —unos ejes vacíos parecerían una medida que
     * salió plana— y se dice qué se quedó fuera y por qué.
     */
    @Test
    fun sinNingunaLecturaQueDibujar() {
        capture(
            "stats_chart_no_points",
            ComprehensionChart(
                options = options(),
                selected = bucket,
                cloud = emptyList(),
                curve = BucketCurve.NotEnoughObservations(observations = 0, needed = 8),
                target = target,
                leftOut = LeftOutReadings(notMeasured = 3, inCount = 2),
            ),
        )
    }

    /** La misma cara con la letra al 200 %, el mayor tamaño que ofrece el sistema (docs/07 §10). */
    @Test
    @Config(qualifiers = "es-rES-w411dp-h2800dp-normal-long-notround-any-420dpi-keyshidden-nonav")
    fun conLaLetraGrande() {
        capture("stats_chart_full_large_font", chart(), fontScale = LARGE_FONT_SCALE)
    }
}

/** El tamaño de letra grande de Android (200 %), el mayor que ofrece el sistema sin accesibilidad. */
private const val LARGE_FONT_SCALE = 2f
