package app.lectio.feature.experiments

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.domain.ExperimentSlotProblem
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * La sección de la siguiente sesión del informe: **quién lleva botón y quién no**.
 *
 * Es la guarda del defecto que esta aplicación ha pagado tres veces (docs/09 G293, G325, G326): un
 * destino enlazado pero inalcanzable, un botón que no hace nada, una pantalla a la que solo se llega
 * terminando otra cosa. Aquí la regla es una sola —**si no se puede empezar, no hay botón; si hay
 * botón, manda el intent que lo empieza**— y se comprueba en los cinco estados que la tarjeta tiene.
 *
 * Lo que la captura no puede ver es el toque: `RunScreenshotTest` enseña cómo queda cada estado, y esto
 * comprueba qué sale de él.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES")
class RunScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun laPlazaQueTocaOfreceEmpezarlaYElToqueLoPide() {
        val intents = show(state(next = ready()))
        compose.onNodeWithText(START).performScrollTo().performClick()
        withClue("el botón de la plaza tiene que pedir el intent que la escribe, y nada más") {
            intents shouldContainExactly listOf(RunIntent.StartSession)
        }
    }

    /**
     * La plaza ya cumplida **no ofrece reintentar**: no se escribió nada, esa lectura no contaría y
     * reintentar volvería a la misma plaza. Lo que trae la siguiente es volver a abrir la pantalla.
     */
    @Test
    fun laPlazaYaCumplidaLoDiceYSeQuedaSinBoton() {
        show(state(next = ready(), slotTaken = true))
        compose.onNodeWithText(SLOT_TAKEN, substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(START).assertDoesNotExist()
    }

    /** Escribiendo la sesión el botón sigue ahí y deshabilitado: un doble toque no deja dos sesiones. */
    @Test
    fun mientrasSeEscribeLaSesionElBotonNoResponde() {
        show(state(next = ready(), starting = true))
        compose.onNodeWithText(START).performScrollTo().assertIsNotEnabled()
    }

    /** Un fallo de escritura se dice y el botón se queda: no se escribió nada, la plaza sigue libre. */
    @Test
    fun unFalloAlEmpezarSeDiceYElBotonSigue() {
        show(state(next = ready(), startFailed = true))
        compose.onNodeWithText(START_FAILED, substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(START).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun conLasPlazasLeidasNoHayNadaQueEmpezar() {
        show(state(next = NextSession.AllRead(ExperimentSamples.TOTAL_SLOTS)))
        compose.onNodeWithText(START_PREFIX, substring = true).assertDoesNotExist()
    }

    @Test
    fun conLaPlazaBloqueadaNoHayNadaQueEmpezar() {
        show(state(next = NextSession.Blocked(ExperimentSlotProblem.NO_UNUSED_CURATED_VARIANT)))
        compose.onNodeWithText(START_PREFIX, substring = true).assertDoesNotExist()
    }

    @Test
    fun sinPlanQuePrepararNoHayNadaQueEmpezar() {
        show(state(next = NextSession.Failed))
        compose.onNodeWithText(START_PREFIX, substring = true).assertDoesNotExist()
    }

    /** Sin experimento delante no hay tarjeta, así que tampoco botón. */
    @Test
    fun sinExperimentoNoHayTarjetaNiBoton() {
        show(RunUiState(RunContent.NotFound))
        compose.onNodeWithText(START_PREFIX, substring = true).assertDoesNotExist()
    }

    /** Pinta la pantalla y devuelve la lista donde se van apuntando los intents que salen de ella. */
    private fun show(state: RunUiState): List<RunIntent> {
        val intents = mutableListOf<RunIntent>()
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                RunScreen(state = state, onIntent = { intents += it })
            }
        }
        compose.waitForIdle()
        return intents
    }

    private fun ready() = NextSession.Ready(
        sessionNumber = SESSION_NUMBER,
        totalSessions = ExperimentSamples.TOTAL_SLOTS,
        arm = RunSamples.ARMS[0],
        drift = null,
    )

    private fun state(
        next: NextSession,
        starting: Boolean = false,
        startFailed: Boolean = false,
        slotTaken: Boolean = false,
    ): RunUiState {
        val report = RunSamples.report()
        return RunUiState(
            content = RunMapping.content(report, ExperimentSamples.slots(done = report.done), next),
            starting = starting,
            startFailed = startFailed,
            slotTaken = slotTaken,
        )
    }

    private companion object {
        /** La plaza 5 de las 24: el número va en el botón, que es lo que se toca. */
        const val SESSION_NUMBER = 5

        const val START_PREFIX = "Empezar la sesión"
        const val START = "$START_PREFIX $SESSION_NUMBER"
        const val SLOT_TAKEN = "Esa plaza ya la cumplió otra lectura"
        const val START_FAILED = "No se pudo empezar la sesión"
    }
}
