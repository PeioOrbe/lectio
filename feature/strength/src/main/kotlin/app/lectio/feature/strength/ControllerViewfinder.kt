package app.lectio.feature.strength

import android.util.Log
import androidx.camera.core.SurfaceRequest
import app.lectio.data.strength.camera.StrengthCameraController
import javax.inject.Inject
import javax.inject.Singleton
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
 * **Los deseos se cumplen en orden y gana el último** (un `Channel` de un solo hueco): abrir y cerrar en dos toques
 * seguidos deja la cámara cerrada, que es lo último que se pidió, y nunca dos aperturas a la vez. Corren en un ámbito
 * del proceso, en el hilo principal —CameraX enlaza ahí—, para que un `close` pedido al salir de la sección no lo
 * cancele el ViewModel que se destruye justo después: un encuadre que nadie cierra deja la cámara frontal encendida sin
 * pantalla.
 *
 * Un fallo al abrir —no hay cámara frontal, o no se deja— se dice en [failed] y va a logcat con su tipo; uno al cerrar
 * solo a logcat, porque no hay nada que la pantalla pueda hacer con él (el controlador dice que cerrar no lanza nunca).
 *
 * **Lo que no hace**: no mira si se está grabando, porque no hace falta. Lo que se pide con una captura preparada o en
 * curso, el controlador lo apunta y lo cumple al parar —su KDoc lo dice—, así que pedir el encuadre o soltarlo no toca
 * el códec; y como el encuadre es null mientras se graba, la pantalla de Fuerza tampoco lo pinta entonces.
 */
@Singleton
class ControllerViewfinder @Inject constructor(private val controller: StrengthCameraController) : StrengthViewfinder {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val wishes = Channel<Boolean>(Channel.CONFLATED)
    private val mutableFailed = MutableStateFlow(false)

    override val request: StateFlow<SurfaceRequest?> = controller.viewfinder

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
                controller.openViewfinder()
            } else {
                controller.closeViewfinder()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (open) mutableFailed.value = true
            val what = if (open) "abrir" else "cerrar"
            Log.w(TAG, "el encuadre de la fuerza no se pudo $what: ${failure.javaClass.name}")
        }
    }

    private companion object {
        const val TAG = "LectioStrength"
    }
}
