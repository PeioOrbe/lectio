package app.lectio.feature.comprehension

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.QuestionType
import app.lectio.core.testing.LectioScreenshots
import app.lectio.domain.ProbeUnmeasuredReason
import app.lectio.domain.ProbeUnusableReason
import com.github.takahirom.roborazzi.captureRoboImage
import java.time.Duration
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Las cuatro caras de una sonda de retención diferida (docs/06 §7). Las dos que más importan son las de
 * abajo, y no se pueden ver iguales: **«sin medir»** es un resultado del material —al texto del corpus le
 * tocaría una tercera tanda de preguntas y no existe— y **«no se puede abrir»** es un hueco en datos que
 * escribió la propia aplicación. Presentar lo segundo como lo primero es lo que P1 vigila (docs/00 P1).
 *
 * Y lo que ninguna de las cuatro enseña: un WPM —esta pantalla no mide ninguna lectura— y un porcentaje de
 * comprensión, porque tres o cuatro ítems no llegan al suelo de cuatro que un porcentaje necesita (G51).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RetentionProbeScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    private fun capture(
        name: String,
        state: RetentionProbeUiState,
    ) {
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                RetentionProbeScreen(state = state, onIntent = {}, onDone = {})
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/$name.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    @Test
    fun respondiendoUnaSondaDeVeinticuatroHorasDiceCuántoHaPasado() {
        capture(
            "retention_probe_answering",
            RetentionProbeUiState.Answering(
                context = context(),
                questions = (0 until 3).map { question(it) },
                index = 1,
                selected = mapOf("set-1#1" to 2),
                confidence = mapOf("set-1#1" to 3),
            ),
        )
    }

    @Test
    fun laCorrecciónVaEnRecuentoYSinNingúnWpm() {
        capture(
            "retention_probe_reviewed",
            RetentionProbeUiState.Reviewed(
                context = context(ProbeDelay.WhenAnswered(Duration.ofHours(25).plusMinutes(40))),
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
                        question = question(2, type = QuestionType.CAUSAL),
                        selectedIndex = null,
                        isCorrect = false,
                        evidence = "el terreno se hunde con los años",
                    ),
                ),
                tally = Tally(correct = 1, scoring = 3),
            ),
        )
    }

    @Test
    fun sinVarianteParalelaEsSinMedirYSeVeComoUnResultado() {
        // El caso de los doce textos del corpus del MVP: traen la A y la B, y la C no está escrita.
        capture(
            "retention_probe_unmeasured",
            RetentionProbeUiState.Unmeasured(
                // Sin responder: el retraso se dice como una cuenta que sigue corriendo, nunca como
                // «respondida hace 7 días» debajo de «Comprensión no medida» (docs/00 P1).
                context = ProbeContext(
                    textTitle = null,
                    bucket = DelayBucket.DAYS_7,
                    delay = ProbeDelay.SoFar(Duration.ofDays(7)),
                ),
                reason = ProbeUnmeasuredReason.NO_PARALLEL_VARIANT,
            ),
        )
    }

    /** La misma en la tableta (G897): el contenido centrado, sin estirarse a lo ancho. */
    @Test
    @Config(qualifiers = TABLET)
    fun sinVarianteParalelaEsSinMedirYSeVeComoUnResultadoEnLaTableta() {
        // El caso de los doce textos del corpus del MVP: traen la A y la B, y la C no está escrita.
        capture(
            "retention_probe_tablet",
            RetentionProbeUiState.Unmeasured(
                // Sin responder: el retraso se dice como una cuenta que sigue corriendo, nunca como
                // «respondida hace 7 días» debajo de «Comprensión no medida» (docs/00 P1).
                context = ProbeContext(
                    textTitle = null,
                    bucket = DelayBucket.DAYS_7,
                    delay = ProbeDelay.SoFar(Duration.ofDays(7)),
                ),
                reason = ProbeUnmeasuredReason.NO_PARALLEL_VARIANT,
            ),
        )
    }

    @Test
    fun faltaUnaFilaNoEsSinMedirYSeDiceConOtroTítulo() {
        capture(
            "retention_probe_unusable",
            RetentionProbeUiState.Unusable(ProbeUnusableReason.NO_READING_STEP),
        )
    }

    private fun context(delay: ProbeDelay = ProbeDelay.SoFar(Duration.ofHours(24).plusMinutes(12))) = ProbeContext(
        textTitle = "El aforo del Duero",
        bucket = DelayBucket.HOURS_24,
        delay = delay,
    )
}

/** La tableta en vertical: la de las capturas de la biblioteca. */
private const val TABLET = "es-rES-w900dp-h1440dp-xlarge-long-notround-port-xhdpi-keyshidden-nonav"
