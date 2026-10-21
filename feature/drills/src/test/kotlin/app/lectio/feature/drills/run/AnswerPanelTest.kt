package app.lectio.feature.drills.run

import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioReaderTheme
import app.lectio.core.model.DrillType
import app.lectio.engine.drills.stimulus.AgreementAnswer
import app.lectio.engine.drills.stimulus.AnswerFormat
import app.lectio.feature.drills.Screenshots
import io.kotest.assertions.withClue
import io.kotest.matchers.floats.shouldBeGreaterThanOrEqual
import io.kotest.matchers.floats.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Las posiciones de la respuesta (docs/07 §5): en el móvil más estrecho que se admite (360 dp), una fila de
 * seis palabras cortas que se vio en un solo renglón da seis botones que caben enteros, de al menos 48 dp,
 * sin salirse ni aplastar el último.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w360dp-h800dp-normal-long-notround-any-420dpi-keyshidden-nonav")
class AnswerPanelTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun seisPosicionesCabenEnUnMovilEstrecho() {
        var density = Density(1f)
        compose.setContent {
            density = LocalDensity.current
            val trial = Screenshots.firstTrial(DrillType.TARGET_DETECTION, level = 2, density = density.density)
            trial.answer.format shouldBe AnswerFormat.POSITION
            trial.answer.options.size shouldBe POSITIONS
            LectioReaderTheme {
                AnswerPanel(DrillRunUiState.Responding(trial, trialNumber = 1), listOf(POSITIONS), onIntent = {})
            }
        }
        compose.waitForIdle()
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val minWidth = MIN_TOUCH_DP * density.density
        (1..POSITIONS).forEach { position ->
            val bounds = compose.onNode(hasText("$position") and hasClickAction()).fetchSemanticsNode().boundsInRoot
            withClue("la posición $position ($bounds) en $root") {
                bounds.width shouldBeGreaterThanOrEqual minWidth
                bounds.left shouldBeGreaterThanOrEqual root.left
                bounds.right shouldBeLessThanOrEqual root.right
            }
        }
    }

    /** La concordancia (docs/04 §8.2): «Sí» a la izquierda y «No» a la derecha, y responden lo que se guarda. */
    @Test
    fun laConcordanciaSeRespondeConSiYNo() {
        val answers = ArrayList<String>()
        compose.setContent {
            val trial = Screenshots.firstTrial(DrillType.AGREEMENT, level = 1, density = LocalDensity.current.density)
            LectioReaderTheme {
                AnswerPanel(DrillRunUiState.Responding(trial, trialNumber = 1), emptyList(), onIntent = { intent ->
                    if (intent is DrillRunIntent.Answer) answers += intent.given
                })
            }
        }
        compose.waitForIdle()
        val yes = compose.onNode(hasText("Sí") and hasClickAction())
        val no = compose.onNode(hasText("No") and hasClickAction())
        (yes.fetchSemanticsNode().boundsInRoot.right <= no.fetchSemanticsNode().boundsInRoot.left) shouldBe true
        yes.performClick()
        no.performClick()
        answers shouldBe listOf(AgreementAnswer.YES, AgreementAnswer.NO)
    }

    private companion object {
        const val POSITIONS = 6
        const val MIN_TOUCH_DP = 48
    }
}
