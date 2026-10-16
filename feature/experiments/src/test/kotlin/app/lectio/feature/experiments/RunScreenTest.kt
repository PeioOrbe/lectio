package app.lectio.feature.experiments

import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.model.BlockKind
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.StepStatus
import app.lectio.domain.DeviceContext
import app.lectio.domain.ExperimentReport
import app.lectio.domain.ExperimentSlotProblem
import app.lectio.domain.FramePeriodNote
import app.lectio.domain.OtherDeviceNote
import app.lectio.engine.metrics.ScoreFormula
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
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
 *
 * Y dos cosas del informe que una captura no distingue de un texto cualquiera: que la línea de las lecturas
 * de otro móvil sale solo cuando las hay (docs/10 §14a), y que el informe recibe los fragmentos de las
 * sesiones cumplidas, de donde sale el periodo de fotograma medido (docs/08 §3.2).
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

    /** Las lecturas de otro móvil no entran en la comparación, y la pantalla lo dice con sus móviles. */
    @Test
    fun lasLecturasDeOtroMovilSeDicen() {
        val other = OtherDeviceNote(count = 2, models = listOf("Google Pixel 6", "Google Pixel 9"))
        show(state(next = ready(), report = RunSamples.report(otherDevice = other)))
        compose.onNodeWithText(OTHER_DEVICE, substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Google Pixel 6, Google Pixel 9", substring = true).assertIsDisplayed()
    }

    /** Sin lecturas de otro móvil no hay línea: el móvil del preregistro ya está escrito con lo congelado. */
    @Test
    fun sinLecturasDeOtroMovilNoHayLinea() {
        show(state(next = ready()))
        compose.onNodeWithText(OTHER_DEVICE, substring = true).assertDoesNotExist()
    }

    /**
     * El informe pide los fragmentos de cada sesión cumplida y **los usa**: el periodo de fotograma medido
     * vive en ellos (`session_block.framePeriodNanos`), y sin pasarlos al informe diría siempre que no se
     * midió en ninguna lectura. Se cumple una plaza con el caso de uso de verdad, se cierra su lectura
     * medida con un fragmento a 8,33 ms frente a 60 Hz declarados (docs/08 §3.2, G172) y se vuelve a leer
     * el informe, como al volver de la sesión. Pedir los fragmentos y no pasarlos deja este test en rojo.
     */
    @Test
    fun elInformeUsaLosFragmentosDeLasSesionesCumplidas() {
        val rig = RunStartRig()
        val viewModel = rig.viewModel()
        viewModel.refresh()
        idle()
        viewModel.start(DEVICE)
        idle()
        rig.sessions.created.single().first.id shouldBe RunStartRig.NEW_SESSION
        closeMeasured(rig.sessions)
        val mode = rig.sessions.created.single().second.first { it.stepIndex == 0 }.mode
        rig.sessions.blocks[RunStartRig.NEW_SESSION] = listOf(blockAt(mode, FRAME_PERIOD_120_HZ))

        viewModel.refresh()
        idle()
        withClue("una consulta de fragmentos por sesión cumplida, y de ninguna otra") {
            rig.sessions.blocksAsked shouldContainExactly listOf(RunStartRig.NEW_SESSION)
        }
        val frame = viewModel.uiState.value.content.shouldBeInstanceOf<RunContent.Ready>().framePeriod
        withClue("la lectura cerrada y medida trae su periodo, y la desviación sale de él") {
            frame.readings shouldBe 1
            frame.measured shouldBe 1
            frame.worstRelativeDeviation.shouldNotBeNull() shouldBe (0.5 plusOrMinus 1e-6)
        }
    }

    /**
     * Una desviación que no es cero y redondearía a «0,0 %» se escribe «menos de 0,1 %»: el periodo
     * declarado, `1e9 / hz`, casi nunca es un número entero de nanosegundos, así que una pantalla sana da
     * justo eso, y un «0,0 %» diría que cuadró exacto (P1).
     */
    @Test
    fun unaDesviacionMinimaNoSeEscribeComoCero() {
        val frame = FramePeriodNote(measured = 1, readings = 1, worstRelativeDeviation = 0.0002)
        show(state(next = ready(), report = RunSamples.report(framePeriod = frame)))
        compose.onNodeWithText("fue de menos de 0,1 %", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("fue de 0,0 %", substring = true).assertDoesNotExist()
    }

    /**
     * Cierra la sesión de la plaza con su lectura medida, como la deja el cuestionario: comprensión, fórmula
     * conocida y el refresco declarado del paso. Las preguntas se quedan pendientes, que es lo que hace que
     * la lectura se mida sola y no como media pareja.
     */
    private fun closeMeasured(sessions: FakeSessions) {
        val (session, steps) = sessions.created.single()
        val closed = session.copy(endedAt = ExperimentSamples.AT, completed = true)
        val read = steps.map { step ->
            if (step.stepIndex != 0) {
                step
            } else {
                step.copy(
                    status = StepStatus.DONE,
                    startedAt = ExperimentSamples.AT,
                    completedAt = ExperimentSamples.AT,
                    completed = true,
                    wordsPresented = 500,
                    activeMillis = 60_000L,
                    achievedWpm = 500.0,
                    excludedFromAnalysis = false,
                    displayRefreshHz = 60f,
                    comprehension = 0.8,
                    comprehensionCorrected = 0.7,
                    effectiveWpm = 350.0,
                    scoreFormulaId = ScoreFormula.CHANCE_CORRECTED,
                )
            }
        }
        sessions.created[0] = closed to read
    }

    /** Un fragmento del paso 0 de la sesión de la plaza, leído en [mode], con [framePeriodNanos] medido. */
    private fun blockAt(
        mode: ReadingMode,
        framePeriodNanos: Long,
    ) = BlockRecord(
        id = "fragmento-1", sessionId = RunStartRig.NEW_SESSION, orderIndex = 0, kind = BlockKind.REAL_TEXT,
        mode = mode, startedAt = ExperimentSamples.AT, endedAt = ExperimentSamples.AT,
        nominalWpm = 500, achievedWpm = 500.0, wordsPresented = 500, charsPresented = 0, syllablesPresented = 0,
        itemsPresented = 500, activeMillis = 60_000L, nominalMillis = 60_000L, backtrackCount = 0,
        timingErrorMeanNanos = 0, timingJitterP95Nanos = 0, timingValid = true, timingErrorSignedNanos = 0,
        timingEventCount = 0, framePeriodNanos = framePeriodNanos, comprehension = null,
        comprehensionCorrected = null, accuracy = null, startWordIndex = 0, endWordIndex = 499, stepIndex = 0,
    )

    /** Deja correr lo que el ViewModel lanzó en el hilo principal. */
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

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
        report: ExperimentReport = RunSamples.report(),
    ): RunUiState = RunUiState(
        content = RunMapping.content(report, ExperimentSamples.slots(done = report.done), next),
        starting = starting,
        startFailed = startFailed,
        slotTaken = slotTaken,
    )

    private companion object {
        /** La plaza 5 de las 24: el número va en el botón, que es lo que se toca. */
        const val SESSION_NUMBER = 5

        const val START_PREFIX = "Empezar la sesión"
        const val START = "$START_PREFIX $SESSION_NUMBER"
        const val SLOT_TAKEN = "Esa plaza ya la cumplió otra lectura"
        const val START_FAILED = "No se pudo empezar la sesión"
        const val OTHER_DEVICE = "fuera del móvil del preregistro"

        /** El periodo de fotograma de una pantalla de 120 Hz: la mitad del que declaran 60 Hz. */
        const val FRAME_PERIOD_120_HZ = 8_333_333L

        /** El móvil del preregistro de `ExperimentSamples.run`: la plaza se cumple en él. */
        val DEVICE = DeviceContext(
            deviceModel = ExperimentSamples.run().deviceModel,
            appVersionCode = 1,
            displayRefreshHz = 60f,
            powerSaveActive = false,
        )
    }
}
