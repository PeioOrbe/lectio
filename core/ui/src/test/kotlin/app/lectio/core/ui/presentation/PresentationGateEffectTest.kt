package app.lectio.core.ui.presentation

import android.app.Activity
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.domain.PresentationGate
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * La puerta de la presentación sostenida por las pantallas que presentan (fase 9): mientras
 * [PresentationWindowEffects] está compuesto, [PresentationGate.process] está ocupada, y al quitarlo se
 * libera y lo avisa. Es lo que hace que la cola del modelo no llame con un bloque en curso (docs/08 §8,
 * criterio 3) sin que ninguna pantalla la tome a mano: la toma el efecto que ya llevan todas.
 *
 * Se prueba sobre la del proceso, que es la que toma el efecto. Los tests de la misma JVM la comparten,
 * así que cada uno empieza comprobando que nadie la sostiene y deja la composición que la sostuvo quitada.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class PresentationGateEffectTest {
    @get:Rule
    val compose = createComposeRule()

    private val gate = PresentationGate.process

    /** Sin despachar: cada liberación se cuenta dentro del `exit` que la produce, sin esperar a nadie. */
    private val listener = CoroutineScope(Dispatchers.Unconfined)
    private var releases = 0

    @Before
    fun nadieLaSostieneAlEmpezar() {
        gate.holders.value shouldBe 0
        listener.launch { gate.released.collect { releases++ } }
    }

    @After
    fun dejarDeEscuchar() {
        listener.cancel()
    }

    @Test
    fun mientrasEstaCompuestoLaPuertaEstaOcupadaYAlQuitarloSeLibera() {
        var shown by mutableStateOf(true)
        var activity: Activity? = null
        compose.setContent {
            activity = LocalActivity.current
            if (shown) PresentationWindowEffects()
        }

        compose.runOnIdle {
            gate.isPresenting shouldBe true
            gate.holders.value shouldBe 1
            releases shouldBe 0
            // lo de la ventana sigue haciéndose: la puerta se añade, no lo sustituye
            keepsScreenOn(activity) shouldBe true
            shown = false
        }
        compose.runOnIdle {
            gate.isPresenting shouldBe false
            gate.holders.value shouldBe 0
            releases shouldBe 1
            keepsScreenOn(activity) shouldBe false
        }
    }

    @Test
    fun dosALaVezCuentanDosYSoloLiberaElUltimo() {
        // Como el lector y su calibración en una transición: la puerta sigue ocupada hasta que salen los dos.
        var first by mutableStateOf(true)
        var second by mutableStateOf(true)
        compose.setContent {
            if (first) PresentationWindowEffects()
            if (second) PresentationWindowEffects()
        }

        compose.runOnIdle {
            gate.holders.value shouldBe 2
            first = false
        }
        compose.runOnIdle {
            gate.holders.value shouldBe 1
            gate.isPresenting shouldBe true
            releases shouldBe 0
            second = false
        }
        compose.runOnIdle {
            gate.holders.value shouldBe 0
            gate.isPresenting shouldBe false
            releases shouldBe 1
        }
    }

    @Test
    fun sinActividadTambienLaSostiene() {
        // Sin ventana no hay nada que hacerle, pero se presenta igual: el enter va antes del return temprano
        // y el exit, también en esa salida.
        var shown by mutableStateOf(true)
        compose.setContent {
            CompositionLocalProvider(LocalActivity provides null) {
                if (shown) PresentationWindowEffects()
            }
        }

        compose.runOnIdle {
            gate.isPresenting shouldBe true
            gate.holders.value shouldBe 1
            shown = false
        }
        compose.runOnIdle {
            gate.isPresenting shouldBe false
            gate.holders.value shouldBe 0
            releases shouldBe 1
        }
    }

    @Test
    fun volverAPresentarLaOcupaOtraVezYLiberarlaAvisaOtraVez() {
        var shown by mutableStateOf(true)
        compose.setContent { if (shown) PresentationWindowEffects() }

        compose.runOnIdle { shown = false }
        compose.runOnIdle {
            releases shouldBe 1
            shown = true
        }
        compose.runOnIdle {
            gate.isPresenting shouldBe true
            shown = false
        }
        compose.runOnIdle {
            gate.isPresenting shouldBe false
            releases shouldBe 2
        }
    }

    private fun keepsScreenOn(activity: Activity?): Boolean =
        (checkNotNull(activity).window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) != 0
}
