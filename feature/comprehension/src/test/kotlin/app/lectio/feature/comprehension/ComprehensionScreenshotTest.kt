package app.lectio.feature.comprehension

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.model.QuestionType
import app.lectio.core.testing.LectioScreenshots
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Las tres caras de la comprensión. La que más importa es la tercera: **sin medir** es un
 * resultado y tiene que verse como tal, no como una pantalla rota (docs/00 P1, CLAUDE.md regla 2).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComprehensionScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    private fun capture(
        name: String,
        state: ComprehensionUiState,
    ) {
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                ComprehensionScreen(state = state, onIntent = {}, onDone = {})
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/$name.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    @Test
    fun respondiendoUnaPreguntaConSuEscalaDeSeguridad() {
        capture(
            "comprehension_answering",
            ComprehensionUiState.Answering(
                questions = (0 until 7).map { question(it, trap = it == 6) },
                index = 1,
                selected = mapOf("set-1#1" to 2),
                confidence = mapOf("set-1#1" to 3),
            ),
        )
    }

    /** La misma en la tableta (G897): el contenido centrado, sin estirarse a lo ancho. */
    @Test
    @Config(qualifiers = TABLET)
    fun respondiendoUnaPreguntaConSuEscalaDeSeguridadEnLaTableta() {
        capture(
            "comprehension_answering_tablet",
            ComprehensionUiState.Answering(
                questions = (0 until 7).map { question(it, trap = it == 6) },
                index = 1,
                selected = mapOf("set-1#1" to 2),
                confidence = mapOf("set-1#1" to 3),
            ),
        )
    }

    @Test
    fun laCorreccionConLosTresNumerosYLaEvidencia() {
        capture(
            "comprehension_reviewed",
            ComprehensionUiState.Reviewed(
                items = listOf(
                    ReviewedItem(
                        question = question(0),
                        selectedIndex = 0,
                        isCorrect = true,
                        evidence = "la tubería de un pozo sobresale del suelo",
                    ),
                    ReviewedItem(
                        question = question(1, type = QuestionType.MAIN_IDEA, evidence = null),
                        selectedIndex = 2,
                        isCorrect = false,
                        evidence = null,
                    ),
                    ReviewedItem(
                        question = question(2, trap = true, evidence = null),
                        selectedIndex = null,
                        isCorrect = false,
                        evidence = null,
                    ),
                ),
                result = result(),
                trapFailed = true,
                missingTypes = mapOf(QuestionType.INFERENCE to 2),
            ),
        )
    }

    /** La misma en la tableta (G897): el contenido centrado, sin estirarse a lo ancho. */
    @Test
    @Config(qualifiers = TABLET)
    fun laCorreccionConLosTresNumerosYLaEvidenciaEnLaTableta() {
        capture(
            "comprehension_reviewed_tablet",
            ComprehensionUiState.Reviewed(
                items = listOf(
                    ReviewedItem(
                        question = question(0),
                        selectedIndex = 0,
                        isCorrect = true,
                        evidence = "la tubería de un pozo sobresale del suelo",
                    ),
                    ReviewedItem(
                        question = question(1, type = QuestionType.MAIN_IDEA, evidence = null),
                        selectedIndex = 2,
                        isCorrect = false,
                        evidence = null,
                    ),
                    ReviewedItem(
                        question = question(2, trap = true, evidence = null),
                        selectedIndex = null,
                        isCorrect = false,
                        evidence = null,
                    ),
                ),
                result = result(),
                trapFailed = true,
                missingTypes = mapOf(QuestionType.INFERENCE to 2),
            ),
        )
    }

    @Test
    fun unaEvidenciaLargaSeAcotaYNoTapaLaTarjeta() {
        // El tramo de un orden de sucesos abarca todas las frases que ordena, y el de una idea
        // principal del corpus puede señalar varios párrafos: sin acotar, una tarjeta se comía la
        // corrección entera (lo menor del informe del emulador). El texto sale de `evidenceOf` y no
        // escrito a mano, para que la captura enseñe el recorte de verdad.
        capture(
            "comprehension_reviewed_long_evidence",
            ComprehensionUiState.Reviewed(
                items = listOf(
                    ReviewedItem(
                        question = question(0, type = QuestionType.CAUSAL),
                        selectedIndex = 0,
                        isCorrect = true,
                        evidence = evidenceOf(0, LONG_PASSAGE.length, LONG_PASSAGE),
                    ),
                    ReviewedItem(
                        question = question(1),
                        selectedIndex = 1,
                        isCorrect = false,
                        evidence = "el terreno se hunde con los años",
                    ),
                ),
                result = result(),
                trapFailed = false,
            ),
        )
    }

    @Test
    fun sinMedirEsUnResultadoYSeVeComoTal() {
        capture(
            "comprehension_unmeasured",
            ComprehensionUiState.Unmeasured(
                reason = UnmeasuredReason.NO_QUESTIONS,
                result = result(comprehension = null),
            ),
        )
    }

    private companion object {
        /** Tres párrafos: lo que citó en el emulador una pregunta cuyo tramo abarcaba medio trozo. */
        val LONG_PASSAGE = """
            La estación de aforo del Duero registró en 1987 la crecida más alta del siglo, y el agua
            llegó a la altura del segundo escalón. Primero subió el caudal de los afluentes del norte,
            después cedió un dique menor aguas arriba, y solo entonces se desbordó el canal de riego.

            Aquel episodio cambió la manera de medir. Antes se anotaba el nivel una vez al día, porque
            una lectura diaria bastaba para la contabilidad del riego; desde entonces se registra cada
            quince minutos, así que una crecida se ve formarse y no solo pasar.

            La vega de Tudela no recuperó su forma anterior: el limo depositado levantó el suelo doce
            centímetros en las parcelas bajas, y el canal quedó por debajo de la cota que necesitaba.
        """.trimIndent()
    }
}

/** La tableta en vertical: la de las capturas de la biblioteca. */
private const val TABLET = "es-rES-w900dp-h1440dp-xlarge-long-notround-port-xhdpi-keyshidden-nonav"
