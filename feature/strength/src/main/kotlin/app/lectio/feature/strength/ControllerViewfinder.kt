package app.lectio.feature.strength

import android.util.Log
import androidx.camera.core.SurfaceRequest
import app.lectio.data.strength.camera.ColorSampleBox
import app.lectio.data.strength.camera.StrengthCameraController
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * [StrengthViewfinder] sobre `StrengthCameraController` (`:data:strength`, contrato de la capa B §4.1). **Aquí, y solo
 * aquí, se nombra la cámara de `:data:strength`**, como `AndroidSettingsData` en Ajustes: el resto del módulo habla de
 * [StrengthViewfinder], y los ViewModels se prueban sin cámara.
 *
 * **Uno por pantalla, y cada uno es un dueño del encuadre** (capa E, G826): sin `@Singleton`, cada ViewModel que lo
 * recibe tiene el suyo, y el controlador lo abre y lo cierra **en su nombre** (`openViewfinder(owner)`). El encuadre
 * sigue mientras alguna pantalla lo quiera. Con uno solo para todas, el `close` tardío de Fuerza —que se pausa cuando
 * se abre encima la de los discos— dejaba en negro a la que lo acababa de pedir. Y [request] es **solo de la última
 * pantalla que lo pidió** (`viewfinderFor`): un `SurfaceRequest` se cumple una vez, y la otra ve null, así que no
 * pinta nada que se lleve la superficie al irse. Quien lo recibe lo cierra al acabar (en `onCleared`), o la cámara se
 * queda encendida en su nombre.
 *
 * **Los deseos de cada pantalla se cumplen en orden y gana el último** (un `Channel` de un solo hueco): abrir y cerrar
 * en dos toques seguidos deja la cámara cerrada para ella, que es lo último que pidió, y nunca dos aperturas suyas a la
 * vez. Corren en un ámbito propio, en el hilo principal —CameraX enlaza ahí—, y no en el del ViewModel, para que un
 * `close` pedido al salir no lo cancele el ViewModel que se destruye justo después: un encuadre que nadie cierra deja
 * la cámara frontal encendida sin pantalla. Cuando el ViewModel ya no está, ese ámbito, que solo es suyo, se va con él.
 *
 * Un fallo al abrir —no hay cámara frontal, o no se deja— se dice en [failed] y va a logcat con su tipo; uno al cerrar
 * solo a logcat, porque no hay nada que la pantalla pueda hacer con él (el controlador dice que cerrar no lanza nunca).
 *
 * **Lo que no hace**: no mira si se está grabando, porque no hace falta. Lo que se pide con una captura preparada o en
 * curso, el controlador lo apunta y lo cumple al parar —su KDoc lo dice—, así que pedir el encuadre o soltarlo no toca
 * el códec; y como el encuadre es null mientras se graba, la pantalla de Fuerza tampoco lo pinta entonces.
 */
class ControllerViewfinder @Inject constructor(private val controller: StrengthCameraController) : StrengthViewfinder {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val wishes = Channel<Boolean>(Channel.CONFLATED)
    private val mutableFailed = MutableStateFlow(false)

    /** Lo que pinta esta pantalla: el encuadre mientras sea la última que lo pidió, y null si no. */
    override val request: StateFlow<SurfaceRequest?> = controller.viewfinderFor(owner = this)

    override val failed: StateFlow<Boolean> = mutableFailed.asStateFlow()

    init {
        scope.launch {
            for (open in wishes) fulfil(open)
        }
    }

    override fun open() {
        wishes.trySend(true)
    }

    override fun close() {
        wishes.trySend(false)
    }

    @Suppress("TooGenericExceptionCaught") // lo que la cámara lance al abrir o cerrar no puede tumbar el proceso
    private suspend fun fulfil(open: Boolean) {
        try {
            if (open) {
                mutableFailed.value = false
                controller.openViewfinder(owner = this)
            } else {
                controller.closeViewfinder(owner = this)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (open) mutableFailed.value = true
            val what = if (open) "abrir" else "cerrar"
            Log.w(TAG, "el encuadre de la fuerza no se pudo $what: ${failure.javaClass.name}")
        }
    }

    companion object {
        /**
         * El lado del recuadro donde se lee el color de un disco, como fracción del lado corto del fotograma **tal como
         * se ve**: lo que pinta la pantalla de los discos encima del encuadre, centrado en el fotograma, y lo que lee
         * `ColorSampler` (`ColorSampleBox`, en `:data:strength`, dice cómo se casan los dos).
         */
        const val COLOR_BOX_SIDE_FRACTION: Double = ColorSampleBox.SIDE_FRACTION

        private const val TAG = "LectioStrength"
    }
}
