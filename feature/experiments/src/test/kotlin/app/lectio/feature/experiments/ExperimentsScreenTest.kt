package app.lectio.feature.experiments

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * La tarjeta de la ronda de transferencia: **quién lleva botón y quién no**, que es la misma regla que
 * en la sección de la siguiente sesión del informe (KDoc de [RunScreenTest]).
 *
 * Y lo que la tarjeta sigue sin decir en ninguno de sus estados: **qué prueba es cada lectura**
 * (docs/10 §134c). Empezar la ronda no cambia eso, así que se comprueba aquí al lado del botón.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES")
class ExperimentsScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun laRondaQueTocaOfreceEmpezarlaYElToqueLoPide() {
        val intents = show(ready(TransferCard.Due(readings = 2, missing = null)))
        compose.onNodeWithText(START).performScrollTo().performClick()
        withClue("el botón de la ronda tiene que pedir el intent que la escribe, y nada más") {
            intents shouldContainExactly listOf(ExperimentsIntent.StartRound)
        }
    }

    /** Una ronda a medias se empieza igual: se hace con las lecturas que tienen texto (docs/08 §4.1). */
    @Test
    fun laRondaAMediasTambienSePuedeEmpezar() {
        show(ready(TransferCard.Due(readings = 2, missing = TransferMissing(unsigned = 1, noText = 1))))
        compose.onNodeWithText(START).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun siNoTocaRondaNoHayBoton() {
        show(ready(TransferCard.NotDue(sessionsLeft = 3)))
        compose.onNodeWithText(START).assertDoesNotExist()
    }

    /** Toca y no hay texto para ninguna lectura: se dice qué falta, y no hay nada que empezar. */
    @Test
    fun siNoHayTextoParaNingunaLecturaNoHayBoton() {
        show(ready(TransferCard.Missing(TransferMissing(unsigned = 2, noText = 2))))
        compose.onNodeWithText(START).assertDoesNotExist()
    }

    @Test
    fun mientrasSeEscribeLaRondaElBotonNoResponde() {
        show(ready(TransferCard.Due(readings = 2, missing = null), startingRound = true))
        compose.onNodeWithText(START).performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun unFalloAlEmpezarLaRondaSeDiceYElBotonSigue() {
        show(ready(TransferCard.Due(readings = 2, missing = null), roundFailed = true))
        compose.onNodeWithText(START_FAILED, substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(START).performScrollTo().assertIsDisplayed()
    }

    /**
     * Con el botón delante la tarjeta **sigue sin nombrar ninguna prueba** (docs/10 §134c): dice cuántas
     * lecturas trae la ronda y que no dice qué mide cada una.
     */
    @Test
    fun conLaRondaListaSigueSinDecirQuePruebaEsCadaLectura() {
        show(ready(TransferCard.Due(readings = 2, missing = null)))
        compose.onNodeWithText(HIDDEN, substring = true).performScrollTo().assertIsDisplayed()
    }

    private fun show(state: ExperimentsUiState): List<ExperimentsIntent> {
        val intents = mutableListOf<ExperimentsIntent>()
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                ExperimentsScreen(state = state, onIntent = { intents += it })
            }
        }
        compose.waitForIdle()
        return intents
    }

    private fun ready(
        transfer: TransferCard,
        startingRound: Boolean = false,
        roundFailed: Boolean = false,
    ) = ExperimentsUiState(
        content = ExperimentsContent.Ready(
            catalog = ExperimentsMapping.catalog(),
            runs = emptyList(),
            running = null,
            transfer = transfer,
        ),
        startingRound = startingRound,
        roundFailed = roundFailed,
    )

    private companion object {
        const val START = "Empezar la ronda"
        const val START_FAILED = "No se pudo empezar la ronda"
        const val HIDDEN = "La aplicación no dice qué mide cada lectura"
    }
}
