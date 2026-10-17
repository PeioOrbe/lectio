package app.lectio.feature.strength

import androidx.camera.core.SurfaceRequest
import kotlinx.coroutines.flow.StateFlow

/**
 * El encuadre de la cámara frontal visto por la sección (fase 12, G750; contrato de la capa B §4.1 y §6.1): lo que la
 * pantalla de Fuerza pinta antes de grabar, para colocar la tableta en el trípode, y la de los discos al fotografiar
 * el color de uno (capa E, G768). Cada pantalla tiene el suyo y es su dueña ([ControllerViewfinder]).
 *
 * La cámara vive en el proceso (`StrengthCameraController`, de `:data:strength`), no en una pantalla: si se enlazara a
 * la entrada de la pila de Fuerza, navegar a la de grabación la cerraría. Esta interfaz es lo que el resto del módulo
 * sabe de ella, para probar los ViewModels sin cámara; la implementa [ControllerViewfinder], el único fichero del
 * módulo que nombra `:data:strength`.
 *
 * [open] y [close] **no esperan**: los cumple quien implementa en su propio ámbito y en el orden en que se piden, y el
 * último que se pide es el que vale. Así un `close` al salir de la sección no lo cancela el ViewModel que se destruye
 * justo después, y la cámara no se queda abierta sin nadie que la mire. **Se pueden pedir con una grabación en
 * curso**: son lo que quiere la pantalla de Fuerza, y se cumplen al parar, sin tocar el códec.
 *
 * **Lo que no hace**: no graba ni decide nada de una sesión. Grabar es de `StartStrengthSession`, que vuelve a enlazar
 * la cámara al empezar (§4.1).
 */
interface StrengthViewfinder {
    /**
     * Lo que pinta `CameraXViewfinder`; null con el encuadre cerrado, todavía abriéndose, mientras se graba o mientras
     * lo pinta otra pantalla —la última que lo pidió, que es la única a la que va (capa E, G769)—.
     */
    val request: StateFlow<SurfaceRequest?>

    /** El último [open] no se pudo cumplir: no hay cámara frontal, o no se dejó abrir. Lo borra el siguiente [open]. */
    val failed: StateFlow<Boolean>

    fun open()

    fun close()
}
