package app.lectio.core.ui.presentation

import android.app.Activity
import android.view.View
import android.view.Window
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.domain.PresentationGate
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * La ventana del lector cómodo (G587, G619): barras ocultas y pantalla encendida, **sin** la puerta de la
 * presentación y sin el modo de más refresco, con las mismas cuentas por ventana que el RSVP para que
 * entrar o salir uno no le quite al otro lo suyo. Y soltar la pantalla no enseña las barras (ajuste 10).
 *
 * Lo que se le hace a la ventana se apunta con [PresentingWindows.actions] cambiado por uno que apunta y
 * delega en el de verdad: la pantalla encendida y el modo se comprueban además en la ventana, y las
 * barras solo por lo apuntado, porque es la única forma fiable de verlas aquí —y de ver que no se enseñan
 * ni un instante, que el estado final no diría—.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ReadingWindowEffectsTest {
    @get:Rule
    val compose = createComposeRule()

    private val gate = PresentationGate.process
    private val recorder = RecordingActions(AndroidWindowActions)
    private var realActions: WindowActions = AndroidWindowActions

    @Before
    fun apuntarLoQueSeLeHaceALaVentana() {
        gate.holders.value shouldBe 0
        realActions = PresentingWindows.actions
        PresentingWindows.actions = recorder
    }

    @After
    fun devolverLaVentanaDeVerdad() {
        PresentingWindows.actions = realActions
    }

    @Test
    fun ocultaLasBarrasYEnciendeLaPantallaSinTomarLaPuertaNiElRefresco() {
        var shown by mutableStateOf(false)
        var activity: Activity? = null
        compose.setContent {
            activity = LocalActivity.current
            if (shown) ReadingWindowEffects(keepScreenOn = true)
        }
        compose.runOnIdle {
            setPreferredMode(activity, MODE_BEFORE)
            shown = true
        }
        compose.runOnIdle {
            recorder.barsHidden shouldBe true
            keepsScreenOn(activity) shouldBe true
            // leer en páginas no presenta: la cola del PC puede trabajar (G606) y el modo no se toca (G587)
            gate.holders.value shouldBe 0
            gate.isPresenting shouldBe false
            preferredMode(activity) shouldBe MODE_BEFORE
            recorder.log shouldNotContain PREFER_MODE
            shown = false
        }
        compose.runOnIdle {
            recorder.barsHidden shouldBe false
            keepsScreenOn(activity) shouldBe false
            preferredMode(activity) shouldBe MODE_BEFORE
            recorder.log shouldNotContain PREFER_MODE
        }
    }

    @Test
    fun sinPantallaEncendidaSoloOcultaLasBarras() {
        var activity: Activity? = null
        compose.setContent {
            activity = LocalActivity.current
            ReadingWindowEffects(keepScreenOn = false)
        }
        compose.runOnIdle {
            recorder.barsHidden shouldBe true
            keepsScreenOn(activity) shouldBe false
            recorder.log shouldContainExactly listOf(HIDE_BARS)
        }
    }

    @Test
    fun soltarYVolverATomarLaPantallaNoEnsenaLasBarras() {
        // G620: tras un rato sin tocar nada se suelta la pantalla. Con un solo efecto con las dos claves,
        // soltarla desharía y reharía el inmersivo, y la última salida enseñaría las barras un instante.
        var held by mutableStateOf(true)
        var activity: Activity? = null
        compose.setContent {
            activity = LocalActivity.current
            ReadingWindowEffects(keepScreenOn = held)
        }
        compose.runOnIdle {
            keepsScreenOn(activity) shouldBe true
            recorder.barsHidden shouldBe true
            recorder.log.clear()
            held = false
        }
        compose.runOnIdle {
            keepsScreenOn(activity) shouldBe false
            recorder.log shouldContainExactly listOf(SCREEN_OFF)
            recorder.log.clear()
            held = true
        }
        compose.runOnIdle {
            keepsScreenOn(activity) shouldBe true
            recorder.log shouldContainExactly listOf(SCREEN_ON)
        }
    }

    @Test
    fun conElRsvpEncimaSaleElRsvpYSiguenLasBarrasOcultasYLaPantallaEncendida() {
        // «Entrenar desde aquí» y la vuelta: los dos compuestos a la vez en la misma ventana, y sale el RSVP
        var comfort by mutableStateOf(false)
        var rsvp by mutableStateOf(false)
        var activity: Activity? = null
        compose.setContent {
            activity = LocalActivity.current
            if (comfort) ReadingWindowEffects(keepScreenOn = true)
            if (rsvp) PresentationWindowEffects()
        }
        compose.runOnIdle {
            setPreferredMode(activity, MODE_BEFORE)
            comfort = true
        }
        compose.runOnIdle { rsvp = true }
        compose.runOnIdle {
            // el RSVP tiene lo suyo: la puerta y el modo alto, que el cómodo no había pedido
            gate.holders.value shouldBe 1
            preferredMode(activity) shouldNotBe MODE_BEFORE
            keepsScreenOn(activity) shouldBe true
            recorder.barsHidden shouldBe true
            recorder.log.clear()
            rsvp = false
        }
        compose.runOnIdle {
            // sale el RSVP: suelta la puerta y repone el modo, y nada más
            gate.holders.value shouldBe 0
            preferredMode(activity) shouldBe MODE_BEFORE
            keepsScreenOn(activity) shouldBe true
            // el registro se vació antes de salir el RSVP: que no haya un «enseñar» es que siguen ocultas
            recorder.log shouldNotContain SHOW_BARS
            recorder.log shouldContainExactly listOf(PREFER_MODE)
            comfort = false
        }
        compose.runOnIdle {
            recorder.barsHidden shouldBe false
            keepsScreenOn(activity) shouldBe false
        }
    }

    @Test
    fun conElRsvpEncimaSaleElComodoYElRsvpLoConservaTodo() {
        var comfort by mutableStateOf(true)
        var rsvp by mutableStateOf(false)
        var activity: Activity? = null
        compose.setContent {
            activity = LocalActivity.current
            if (comfort) ReadingWindowEffects(keepScreenOn = true)
            if (rsvp) PresentationWindowEffects()
        }
        compose.runOnIdle { rsvp = true }
        var presentingMode = MODE_BEFORE
        compose.runOnIdle {
            presentingMode = preferredMode(activity)
            recorder.barsHidden shouldBe true
            recorder.log.clear()
            comfort = false
        }
        compose.runOnIdle {
            // el RSVP sigue presentando: ni las barras, ni la pantalla, ni el modo, ni la puerta se mueven
            recorder.log.shouldBeEmpty()
            keepsScreenOn(activity) shouldBe true
            preferredMode(activity) shouldBe presentingMode
            gate.holders.value shouldBe 1
            rsvp = false
        }
        compose.runOnIdle {
            recorder.log shouldContainExactly listOf(PREFER_MODE, SHOW_BARS, SCREEN_OFF)
            keepsScreenOn(activity) shouldBe false
            gate.holders.value shouldBe 0
        }
    }

    @Test
    fun sinActividadNoHaceNadaNiTomaLaPuerta() {
        compose.setContent {
            CompositionLocalProvider(LocalActivity provides null) { ReadingWindowEffects(keepScreenOn = true) }
        }
        compose.runOnIdle {
            recorder.log.shouldBeEmpty()
            gate.holders.value shouldBe 0
        }
    }

    private fun keepsScreenOn(activity: Activity?): Boolean =
        (checkNotNull(activity).window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) != 0

    private fun preferredMode(activity: Activity?): Int =
        checkNotNull(activity).window.attributes.preferredDisplayModeId

    private fun setPreferredMode(
        activity: Activity?,
        mode: Int,
    ) {
        val window = checkNotNull(activity).window
        window.attributes = window.attributes.also { it.preferredDisplayModeId = mode }
    }

    /** Apunta cada cosa que se le hace a la ventana y la hace de verdad. */
    private class RecordingActions(private val real: WindowActions) : WindowActions {
        val log = mutableListOf<String>()

        /** Las barras están ocultas si lo último que se les hizo fue ocultarlas. */
        val barsHidden: Boolean get() = log.lastOrNull { it == HIDE_BARS || it == SHOW_BARS } == HIDE_BARS

        override fun hideBars(
            window: Window,
            view: View,
        ) {
            log += HIDE_BARS
            real.hideBars(window, view)
        }

        override fun showBars(
            window: Window,
            view: View,
        ) {
            log += SHOW_BARS
            real.showBars(window, view)
        }

        override fun keepScreenOn(
            window: Window,
            on: Boolean,
        ) {
            log += if (on) SCREEN_ON else SCREEN_OFF
            real.keepScreenOn(window, on)
        }

        override fun preferMode(
            window: Window,
            modeId: Int,
        ) {
            log += PREFER_MODE
            real.preferMode(window, modeId)
        }
    }

    private companion object {
        /** Un modo que ningún display de Robolectric tiene: el efecto del RSVP nunca lo pide, solo lo repone. */
        const val MODE_BEFORE = 42

        const val HIDE_BARS = "ocultar barras"
        const val SHOW_BARS = "enseñar barras"
        const val SCREEN_ON = "pantalla encendida"
        const val SCREEN_OFF = "pantalla libre"
        const val PREFER_MODE = "modo preferido"
    }
}
