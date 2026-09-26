package app.lectio.feature.stats

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.domain.ComprehensionChart
import app.lectio.feature.stats.ComprehensionChartFixtures.chart
import app.lectio.feature.stats.ComprehensionChartFixtures.curve
import app.lectio.feature.stats.ComprehensionChartFixtures.reading
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Lo que el gráfico de docs/07 §8.1 **afirma** en cada estado, que es lo que una captura no puede probar:
 * la captura enseña cómo queda y esto comprueba qué dice.
 *
 * Cada prueba tiene dos mitades, y la segunda es la que se olvida: que esté la frase que toca **y** que no
 * esté la que sería falsa. Las tres cosas que se vigilan aquí:
 *
 * 1. **La sostenible nunca sale sin su objetivo.** Se define como el WPM en el que la curva cruza el
 *    objetivo, así que un «N WPM» suelto no significa nada. También sin lienzo, que es el caso que se
 *    escapó: observaciones en `adaptive_update` y ninguna lectura dibujable.
 * 2. **La leyenda describe el dibujo.** Con lecturas a una sola velocidad no hay curva ni banda que
 *    dibujar, y anunciarlas dejaría un punto suelto debajo de la leyenda de dos cosas que no están. Al
 *    revés también: con tramo, la leyenda sale.
 * 3. **El selector se anuncia como selector.** Con TalkBack, «botón» no dice que detrás haya dieciséis
 *    nubes; `Role.DropdownList` sí (docs/07 §10).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h1900dp-normal-long-notround-any-420dpi-keyshidden-nonav")
class ComprehensionChartSectionTest {

    @get:Rule
    val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun show(
        chart: ComprehensionChart,
        previousObservations: Int? = null,
    ) {
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                ComprehensionChartSection(
                    chart = chart,
                    previousObservations = previousObservations,
                    onSelectBucket = {},
                    onShowPreviousCurve = {},
                )
            }
        }
        compose.waitForIdle()
    }

    /** La cadena tal como la pinta la pantalla: sin argumentos no se formatea, para no tocar los `%%`. */
    private fun string(
        @StringRes id: Int,
        vararg args: Any,
    ): String = if (args.isEmpty()) context.getString(id) else context.getString(id, *args)

    /** Cuántos nodos dicen exactamente esto: 0 es «no aparece». */
    private fun nodes(text: String): Int = compose.onAllNodesWithText(text).fetchSemanticsNodes().size

    /**
     * Sin ninguna lectura dibujable —observaciones en el estado y ningún punto— la cifra de la sostenible
     * sale, porque las observaciones existen (G315), y **con su objetivo**: es el WPM en el que la curva lo
     * cruza. Lo que no sale es la nota de la línea de trazos, porque no hay ninguna línea dibujada.
     */
    @Test
    fun sinLienzoLaSostenibleSigueSaliendoConSuObjetivo() {
        show(chart(cloud = emptyList()))

        nodes(string(R.string.stats_chart_no_points)) shouldBe 1
        nodes(string(R.string.stats_chart_sustainable_label)) shouldBe 1
        nodes(string(R.string.stats_chart_target_label)) shouldBe 1
        nodes(string(R.string.stats_chart_target_value, RAW_PERCENT, CORRECTED_PERCENT)) shouldBe 1
        nodes(string(R.string.stats_chart_target_no_line, OPTIONS, RAW_PERCENT, CORRECTED_PERCENT)) shouldBe 1
        nodes(string(R.string.stats_chart_target_note, OPTIONS, RAW_PERCENT, CORRECTED_PERCENT)) shouldBe 0
    }

    /** Con lienzo el objetivo es una línea de verdad, y su nota es la que habla de la línea. */
    @Test
    fun conLienzoElObjetivoEsUnaLineaYLoDiceAsi() {
        show(chart())

        nodes(string(R.string.stats_chart_target_note, OPTIONS, RAW_PERCENT, CORRECTED_PERCENT)) shouldBe 1
        nodes(string(R.string.stats_chart_target_no_line, OPTIONS, RAW_PERCENT, CORRECTED_PERCENT)) shouldBe 0
    }

    /**
     * Doce observaciones y dos lecturas dibujables, las dos al mismo WPM: `comprehensionCurveSamples` no tiene
     * dónde muestrear, así que no hay curva ni banda en el dibujo y la leyenda no las anuncia. Dice lo que
     * pasa, que es otra cosa: a una sola velocidad no hay forma que dibujar.
     */
    @Test
    fun conLecturasAUnaSolaVelocidadNoSeAnunciaNiCurvaNiBanda() {
        show(chart(cloud = listOf(reading(SINGLE_WPM, 0.80), reading(SINGLE_WPM, 0.78))))

        nodes(string(R.string.stats_chart_curve_legend, OBSERVATIONS)) shouldBe 0
        nodes(string(R.string.stats_chart_band_legend)) shouldBe 0
        nodes(string(R.string.stats_chart_curve_single_speed, SINGLE_WPM.toInt(), OBSERVATIONS)) shouldBe 1
    }

    /** Y la mitad simétrica: con lecturas a varias velocidades la curva se dibuja y su leyenda sale. */
    @Test
    fun conLecturasAVariasVelocidadesLaLeyendaDeLaCurvaSiSale() {
        show(chart())

        nodes(string(R.string.stats_chart_curve_legend, OBSERVATIONS)) shouldBe 1
        nodes(string(R.string.stats_chart_band_legend)) shouldBe 1
        nodes(string(R.string.stats_chart_curve_single_speed, FIRST_WPM, OBSERVATIONS)) shouldBe 0
    }

    /** La curva de antes no se dibuja por lo mismo, y su leyenda de trazos tampoco la anuncia. */
    @Test
    fun laCurvaDeAntesTampocoSeAnunciaSiNoHayTramo() {
        show(
            chart(
                previous = curve(shiftWpm = PREVIOUS_SHIFT_WPM),
                cloud = listOf(reading(SINGLE_WPM, 0.80), reading(SINGLE_WPM, 0.78)),
            ),
            previousObservations = PREVIOUS_OBSERVATIONS,
        )

        nodes(string(R.string.stats_chart_previous_legend, PREVIOUS_OBSERVATIONS)) shouldBe 0
        nodes(string(R.string.stats_chart_previous_flat, PREVIOUS_OBSERVATIONS)) shouldBe 1
    }

    /**
     * El selector se anuncia como lista desplegable y no como botón: `menuAnchor(PrimaryNotEditable)` le
     * pone `Role.DropdownList`. Con un `TextButton` esto vale 0, que es lo que pasaba.
     */
    @Test
    fun elSelectorDeGrupoSeAnunciaComoListaDesplegable() {
        show(chart())

        val dropdowns = compose
            .onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.DropdownList))
            .fetchSemanticsNodes()
            .size
        dropdowns shouldBeGreaterThan 0
        nodes(string(R.string.stats_chart_bucket_change)) shouldBe 1
    }
}

/** Los números de la fixture: el objetivo de `ComprehensionChartFixtures` en las dos escalas y su *k*. */
private const val RAW_PERCENT = 85
private const val CORRECTED_PERCENT = 80
private const val OPTIONS = 4

/** Las observaciones de la curva de la fixture, y el primer WPM de su nube. */
private const val OBSERVATIONS = 12
private const val FIRST_WPM = 320

/** La velocidad única de las dos lecturas del caso sin tramo, y el desplazamiento de la curva de antes. */
private const val SINGLE_WPM = 420.0
private const val PREVIOUS_SHIFT_WPM = -70.0
