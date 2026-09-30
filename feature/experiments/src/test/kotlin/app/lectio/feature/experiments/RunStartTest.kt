package app.lectio.feature.experiments

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionPlanKind
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * **El cable entero de «Empezar la sesión N»**, de la tarjeta al caso de uso y de su respuesta a la
 * navegación, con `PlanExperimentSession` y `StartExperimentSession` de verdad ([RunStartRig]).
 *
 * Las dos cosas que solo se ven aquí:
 *  - con la plaza libre se escribe **una** sesión con sus dos pasos, la plaza queda atada a ella y la
 *    navegación va a su anfitrión **una sola vez**;
 *  - con la plaza ya cumplida por otra lectura **no se escribe nada y no se navega**, porque esa sesión
 *    no contaría en el experimento (`Started.SlotTaken`). Navegar ahí sería llevar a leer una medida
 *    fantasma, gastando además el trozo de la plaza.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES")
class RunStartTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun empezarEscribeLaSesionDeLaPlazaYNavegaUnaSolaVez() {
        val rig = RunStartRig()
        val started = show(rig)

        compose.onNodeWithText(firstSlotButton()).performScrollTo().performClick()
        compose.waitForIdle()

        started shouldContainExactly listOf(RunStartRig.NEW_SESSION)
        val (session, steps) = rig.sessions.created.single()
        session.id shouldBe RunStartRig.NEW_SESSION
        session.plannedBy shouldBe SessionOrigin.EXPERIMENT
        session.planKind shouldBe SessionPlanKind.EXPERIMENT
        withClue("la sesión dice de qué experimento y de qué condición es, o el informe no la vería") {
            session.experimentRunId shouldBe ExperimentSamples.run().id
            session.experimentArm shouldBe ReadingMode.RSVP.name
        }
        withClue("la lectura y sus preguntas: sin ellas la sesión no mide nada (regla 2)") {
            steps.map { it.stepIndex } shouldContainExactly listOf(0, 1)
        }
        withClue("la plaza queda atada en el acto, o la siguiente sesión repartiría el mismo trozo") {
            rig.experiments.slots.first().sessionId shouldBe RunStartRig.NEW_SESSION
        }
    }

    /** La pantalla se compone otra vez al volver de la sesión: la sesión ya abierta no se vuelve a abrir. */
    @Test
    fun volverDelInformeNoVuelveAAbrirLaSesionYaEmpezada() {
        val rig = RunStartRig()
        var shown by mutableStateOf(true)
        val started = show(rig) { shown }

        compose.onNodeWithText(firstSlotButton()).performScrollTo().performClick()
        compose.waitForIdle()
        started shouldContainExactly listOf(RunStartRig.NEW_SESSION)

        compose.runOnIdle { shown = false }
        compose.waitForIdle()
        compose.runOnIdle { shown = true }
        compose.waitForIdle()
        withClue("volver al informe no vuelve a navegar a la sesión que ya se abrió") {
            started shouldContainExactly listOf(RunStartRig.NEW_SESSION)
        }
    }

    /**
     * La carrera perdida: entre planificar y tocar el botón, otra lectura cumple la plaza. No se escribe
     * ninguna sesión, no se navega, y la pantalla lo dice.
     */
    @Test
    fun conLaPlazaYaCumplidaNoSeEscribeNadaYNoSeNavega() {
        val rig = RunStartRig()
        val started = show(rig)
        rig.experiments.fill(sessionIndex = 0, sessionId = RunStartRig.OTHER_SESSION)

        compose.onNodeWithText(firstSlotButton()).performScrollTo().performClick()
        compose.waitForIdle()

        withClue("esa lectura no contaría en el experimento: llevar a leerla sería una medida fantasma") {
            started.shouldBeEmpty()
        }
        withClue("`SlotTaken` llega sin haber escrito nada") { rig.sessions.created.shouldBeEmpty() }
        rig.experiments.slots.first().sessionId shouldBe RunStartRig.OTHER_SESSION
        compose.onNodeWithText(SLOT_TAKEN, substring = true).performScrollTo().assertIsDisplayed()
        withClue("sin botón: reintentar volvería a la misma plaza cumplida") {
            compose.onNodeWithText(firstSlotButton()).assertDoesNotExist()
        }
    }

    /** Con el experimento cerrado no hay plaza que enseñar, así que no hay nada que empezar. */
    @Test
    fun conElExperimentoCerradoNoHayNadaQueEmpezar() {
        val rig = RunStartRig(ExperimentSamples.run(endedAt = ExperimentSamples.AT))
        val started = show(rig)
        compose.onNodeWithText(START_PREFIX, substring = true).assertDoesNotExist()
        started.shouldBeEmpty()
        rig.experiments.slots.first().sessionId.shouldBeNull()
    }

    /** Pinta la ruta con el ViewModel del arnés y devuelve las sesiones a las que se navega. */
    private fun show(
        rig: RunStartRig,
        visible: () -> Boolean = { true },
    ): List<String> {
        val viewModel = rig.viewModel()
        val started = mutableListOf<String>()
        compose.setContent {
            if (visible()) {
                LectioTheme(dynamicColor = false) {
                    RunRoute(onStartSession = { started += it }, onBack = {}, viewModel = viewModel)
                }
            }
        }
        compose.waitForIdle()
        return started
    }

    /** La primera plaza sin cumplir es la 0, y para quien lee es «la sesión 1». */
    private fun firstSlotButton() = "$START_PREFIX 1"

    private companion object {
        const val START_PREFIX = "Empezar la sesión"
        const val SLOT_TAKEN = "Esa plaza ya la cumplió otra lectura"
    }
}
