package app.lectio.feature.strength

import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.model.StrengthExercise
import app.lectio.domain.strength.LiveLinkState
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * **Parar es mantener pulsado, y atrás no para** (G807; contrato de la capa B §6.1). Un toque suelto no corta una
 * sesión de 45 minutos; un segundo pulsado sí. Y la ruta, con el ViewModel de verdad sobre la grabación del proceso:
 * atrás deja la grabación como estaba y dice cómo se para, y la pantalla se queda encendida mientras se mira.
 *
 * El segundo corre en el reloj de fotogramas de la prueba (`mainClock`), que es el que usa el botón: así se ve el
 * umbral sin esperar de verdad.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES")
class RecordingScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun mantenerPulsadoUnSegundoPara() {
        val intents = show()
        compose.mainClock.autoAdvance = false

        holdButton(HOLD_TO_STOP_MILLIS + MARGIN_MILLIS)

        intents shouldContainExactly listOf(RecordingIntent.Stop)
    }

    @Test
    fun unToqueSueltoNoPara() {
        val intents = show()
        compose.mainClock.autoAdvance = false

        holdButton(HOLD_TO_STOP_MILLIS / 3L)
        compose.mainClock.advanceTimeBy(HOLD_TO_STOP_MILLIS * 2L)

        withClue("soltar antes del segundo vacía el botón y no para") { intents.shouldBeEmpty() }
    }

    /**
     * La serie se cierra tras su pausa mientras se mantiene pulsado, y el segundo sigue contando (L6-4): el botón es el
     * mismo y está en el mismo sitio en serie y en el descanso. En la tableta, donde todo cabe y la fila de abajo no se
     * mueve con lo de arriba.
     */
    @Test
    @Config(qualifiers = TABLET)
    fun siElPanelCambiaMientrasSeMantieneElSegundoSigueContando() {
        val state = mutableStateOf(RecordingUiState(link = LiveLinkState.SENDING, panel = IN_SET))
        val intents = mutableListOf<RecordingIntent>()
        compose.setContent {
            LectioTheme(dynamicColor = false) { RecordingScreen(state = state.value, onIntent = { intents += it }) }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        val button = compose.onNodeWithText(text(R.string.strength_hold_to_stop))

        button.performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(HOLD_TO_STOP_MILLIS / 2L)
        state.value = state.value.copy(panel = REST)
        compose.mainClock.advanceTimeBy(HOLD_TO_STOP_MILLIS / 2L + MARGIN_MILLIS)

        withClue("con el panel cambiado bajo el dedo, el segundo pulsado para igual") {
            intents shouldContainExactly listOf(RecordingIntent.Stop)
        }
        button.performTouchInput { up() }
    }

    @Test
    fun parandoElBotonYaNoResponde() {
        val intents = show(RecordingUiState(link = LiveLinkState.OFFLINE, stopping = true))
        compose.mainClock.autoAdvance = false

        holdButton(HOLD_TO_STOP_MILLIS * 2L)

        intents.shouldBeEmpty()
    }

    @Test
    fun atrasNoParaDiceComoPararseYLaPantallaSeQuedaEncendida() {
        val world = StrengthWorld(pairing = null)
        val recording = runBlocking { world.host.start(DEVICE) }
        val viewModel = world.recordingViewModel()
        val ended = mutableListOf<String>()
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                RecordingRoute(sessionId = recording.sessionId, onEnded = { ended += it }, viewModel = viewModel)
            }
        }
        compose.waitForIdle()
        withClue("mientras se graba, la pantalla no se apaga (FLAG_KEEP_SCREEN_ON)") {
            (compose.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) shouldBe
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        }

        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()

        compose.onNodeWithText(text(R.string.strength_back_hint)).assertExists()
        withClue("atrás no para nada: la grabación sigue y no se va a ninguna parte") {
            world.host.active.value.shouldNotBeNull()
            world.camera.stops shouldBe 0
            ended.shouldBeEmpty()
        }
    }

    private fun show(state: RecordingUiState = RecordingUiState(link = LiveLinkState.SENDING)): List<RecordingIntent> {
        val intents = mutableListOf<RecordingIntent>()
        compose.setContent {
            LectioTheme(dynamicColor = false) { RecordingScreen(state = state, onIntent = { intents += it }) }
        }
        compose.waitForIdle()
        return intents
    }

    /** Pulsa el botón de parar, lo mantiene [millis] en el reloj de la prueba y lo suelta. */
    private fun holdButton(millis: Long) {
        val button = compose.onNodeWithText(text(R.string.strength_hold_to_stop))
        button.performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(millis)
        button.performTouchInput { up() }
        compose.mainClock.advanceTimeByFrame()
    }

    private fun text(id: Int): String = compose.activity.getString(id)

    private companion object {
        /** Un poco más que el segundo, para que la animación llegue al final aunque redondee al fotograma. */
        const val MARGIN_MILLIS = 100L

        /** En serie: la tercera, cuatro sentadillas con 100 kg leídos. */
        val IN_SET = LivePanel.InSet(
            number = 3,
            exercise = ExerciseView(StrengthExercise.SQUAT, unconfirmed = false),
            reps = 4,
            load = LoadView.Read(100.0),
        )

        /** La misma serie, cerrada por su pausa, en el descanso sin pregunta: con «Corregir esta serie» al lado. */
        val REST = LivePanel.Rest(
            set = SetView(
                number = 3,
                exercise = ExerciseView(StrengthExercise.SQUAT, unconfirmed = false),
                reps = 4,
                repsUnconfirmed = false,
                fullRange = null,
                load = LoadView.Read(100.0),
            ),
            restMicros = 0,
            pauseMillis = 15_000,
            question = null,
        )
    }
}
