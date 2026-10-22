package app.lectio.feature.experiments

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.model.ExperimentCatalog
import app.lectio.core.model.ExperimentId
import app.lectio.core.model.ExperimentMetric
import app.lectio.core.model.TextGenre
import app.lectio.core.model.UserPreferences
import app.lectio.core.testing.LectioScreenshots
import app.lectio.domain.PreregisterResult
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * El preregistro (docs/10 §156b): el formulario de docs/08 §2 con la predicción **redactada desde su
 * estructura**, el aviso con sus palabras, el experimento que agrupa con sus palabras por fijación, y
 * las negativas que hoy son el caso real —faltan textos de calidad A— y la del tope de los grupos.
 *
 * El único WPM que sale aquí es el **objetivo**, que es una consigna y no un resultado (docs/10 §179a).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SetupScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    /** B, con su predicción sugerida: sin diferencia, y la prosa la redacta desde ahí. */
    @Test
    @Config(qualifiers = TALL)
    fun laPrediccionSugeridaDeBSinDiferencia() {
        capture("setup_no_difference", state(ExperimentId.B_RSVP_VS_CONVENTIONAL))
    }

    /** La misma en la tableta (G897): el contenido centrado, sin estirarse a lo ancho. */
    @Test
    @Config(qualifiers = TABLET_TALL)
    fun laPrediccionSugeridaDeBSinDiferenciaEnLaTableta() {
        capture("setup_tablet", state(ExperimentId.B_RSVP_VS_CONVENTIONAL))
    }

    /** D, con la predicción abierta y a favor de una condición, y sus palabras por fijación. */
    @Test
    @Config(qualifiers = TALL)
    fun laPrediccionAbiertaDeDAFavorDeUnaCondicion() {
        capture("setup_favors_arm", state(ExperimentId.D_CHUNKED_VS_WORD_BY_WORD))
    }

    /** La comprensión se elige en puntos y se guarda en su escala: la prosa lo dice en puntos. */
    @Test
    @Config(qualifiers = TALL)
    fun unaPrediccionSobreLaComprension() {
        val form = form(ExperimentId.B_RSVP_VS_CONVENTIONAL)
        capture(
            "setup_comprehension",
            SetupUiState(
                form = form.copy(
                    prediction = SetupMapping.withMetric(form.prediction, ExperimentMetric.COMPREHENSION_RAW),
                ),
            ),
        )
    }

    /** La negativa de hoy, con sus dos cifras y el género que se pidió. */
    @Test
    @Config(qualifiers = TALL)
    fun faltanTextosDeCalidadA() {
        capture(
            "setup_rejected_texts",
            state(
                ExperimentId.B_RSVP_VS_CONVENTIONAL,
                rejection = PreregisterResult.NotEnoughTexts(
                    needed = ExperimentSamples.TOTAL_SLOTS,
                    available = 0,
                    genre = TextGenre.DIVULGACION,
                ),
            ),
        )
    }

    /** El tope de la condición agrupada, con el WPM pedido, el tope y el coste fijo que lo fijó. */
    @Test
    @Config(qualifiers = TALL)
    fun elWpmNoCabeEnLaCondicionAgrupada() {
        capture(
            "setup_rejected_wpm",
            state(
                ExperimentId.D_CHUNKED_VS_WORD_BY_WORD,
                rejection = PreregisterResult.WpmTooHighForGroups(
                    targetWpm = 900,
                    maxWpm = 750,
                    fixedCostMillis = 80,
                ),
            ),
        )
    }

    /** Sin hipótesis no hay preregistro, y se dice por qué. */
    @Test
    @Config(qualifiers = TALL)
    fun faltaLaHipotesis() {
        capture(
            "setup_rejected_hypothesis",
            state(ExperimentId.B_RSVP_VS_CONVENTIONAL, rejection = PreregisterResult.EmptyHypothesis),
        )
    }

    /** Con otro en curso: se dice cuál, porque «hay otro» sin decir cuál no se puede arreglar. */
    @Test
    @Config(qualifiers = TALL)
    fun yaHayOtroEnCurso() {
        capture(
            "setup_rejected_another",
            state(
                ExperimentId.B_RSVP_VS_CONVENTIONAL,
                rejection = PreregisterResult.AnotherInProgress(ExperimentSamples.run()),
            ),
        )
    }

    @Test
    @Config(qualifiers = TALL)
    fun elFormularioConLetraGrande() {
        capture("setup_large_font", state(ExperimentId.B_RSVP_VS_CONVENTIONAL), fontScale = LARGE_FONT_SCALE)
    }

    private fun form(id: ExperimentId) = SetupMapping
        .form(ExperimentCatalog.templateOf(id), UserPreferences())
        .copy(name = "¿Me sirve el RSVP?", hypothesis = "Leyendo así entenderé lo mismo que leyendo normal.")

    private fun state(
        id: ExperimentId,
        rejection: PreregisterResult.Rejected? = null,
    ) = SetupUiState(form = form(id), rejection = rejection)

    private fun capture(
        name: String,
        state: SetupUiState,
        fontScale: Float = 1f,
    ) {
        compose.setContent {
            LargeFont(fontScale) {
                LectioTheme(dynamicColor = false) {
                    SetupScreen(state = state, onIntent = {})
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/$name.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    private companion object {
        /** El formulario entero: los cinco controles de la predicción, los diez géneros y el aviso. */
        const val TALL = "es-rES-w411dp-h3600dp-normal-long-notround-any-420dpi-keyshidden-nonav"
    }
}

/** La tableta en vertical, alargada: la de las capturas de la biblioteca. */
private const val TABLET_TALL = "es-rES-w900dp-h2400dp-xlarge-long-notround-port-xhdpi-keyshidden-nonav"
