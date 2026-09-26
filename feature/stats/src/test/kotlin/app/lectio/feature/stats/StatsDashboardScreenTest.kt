package app.lectio.feature.stats

import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.model.AdaptiveBucket
import app.lectio.core.model.GenreFamily
import app.lectio.core.model.ModeFamily
import app.lectio.domain.BucketOption
import app.lectio.domain.ComprehensionChart
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Lo que el **anfitrión** del panel afirma, que no es ninguna cifra: cuántas veces se dice un fallo y hasta
 * dónde llega el selector. Las capturas enseñan cómo queda; esto prueba lo que dice.
 *
 * Las dos cosas que se comprueban aquí se veían solo mirando la pantalla entera, y por eso no las cogía
 * ningún test del estado: una sale de que dos secciones lean **lo mismo**, y la otra de dónde está escrita
 * respecto a las tarjetas de las que habla.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h1900dp-normal-long-notround-any-420dpi-keyshidden-nonav")
class StatsDashboardScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private val bucket = AdaptiveBucket("local", ModeFamily.WORD_BY_WORD, GenreFamily.INFORMATIVE)

    private fun show(dashboard: DashboardUiState) {
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                StatsScreen(
                    state = StatsUiState(loading = false, tab = StatsTab.DASHBOARD, dashboard = dashboard),
                    onIntent = {},
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()
    }

    /** Cuántos nodos dicen exactamente esto: 0 es «no aparece». */
    private fun nodes(text: String): Int = compose.onAllNodesWithText(text).fetchSemanticsNodes().size

    /**
     * «Comparación de modos», «Fatiga vs. velocidad», «Transferencia», «Retrocesos» y «Volumen» salen de
     * **una** lectura, y «Volumen» va al final porque es lo que docs/07 §8.2 pide de ella. Que no se pudiera
     * leer es **un** hecho: escribirlo dos veces en la misma pantalla lo convierte en dos cosas distintas que
     * fallaron.
     */
    @Test
    fun unFalloDeLaLecturaDeLasTarjetasSeDiceUnaSolaVez() {
        show(DashboardUiState(cards = DashboardSection.Failed))
        nodes(context.getString(R.string.stats_dashboard_section_failed)) shouldBe 1
    }

    /**
     * **El selector dice hasta dónde llega** (docs/07 §8.1): con doscientas observaciones de un grupo y tres
     * de otro, elegir el flaco cambia el gráfico y la serie de la sostenible y deja las otras siete tarjetas
     * igual, porque son de todas las lecturas. Sin decirlo, la pantalla dejaba creer que el selector filtraba
     * el panel entero.
     */
    @Test
    fun laPantallaDiceQueElSelectorSoloMueveElGraficoYLaSostenible() {
        show(
            DashboardUiState(
                chart = DashboardSection.Ready(
                    ComprehensionChart(
                        options = listOf(BucketOption(bucket = bucket, observations = 12, points = 14)),
                        selected = bucket,
                    ),
                ),
            ),
        )
        nodes(context.getString(R.string.stats_dashboard_scope_note)) shouldBe 1
    }

    /**
     * Y no se dice cuando **no hay selector**: el gráfico sin leer no ofrece ninguno, y una frase sobre un
     * control que no está en la pantalla hace dudar de lo que sí está.
     */
    @Test
    fun sinGraficoLeidoNoSeHablaDeUnSelectorQueNoEsta() {
        show(DashboardUiState())
        nodes(context.getString(R.string.stats_dashboard_scope_note)) shouldBe 0
    }
}
