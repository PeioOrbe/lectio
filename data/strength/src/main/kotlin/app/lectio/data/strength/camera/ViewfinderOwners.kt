package app.lectio.data.strength.camera

import java.util.WeakHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/*
 * El encuadre con dueños (fase 12, capa E, G826): quién lo quiere y a quién va. Lo usa `StrengthCameraController`, y
 * se prueba sin CameraX (`ViewfinderOwnersTest`). Hacen falta los dos porque hay dos pantallas que lo abren —Fuerza y
 * la de los discos— y se pisaban de dos maneras: el `close` tardío de una cerraba la cámara que la otra acababa de
 * pedir, y un mismo `SurfaceRequest`, que solo se cumple una vez, se lo podía llevar la que se iba.
 */

/**
 * Quién quiere el encuadre: cada pantalla que lo abre es **un dueño**, por su identidad, y el encuadre se quiere
 * mientras quede alguno. Así el `close` tardío de una pantalla —Fuerza, que se pausa al abrirse encima la de los
 * discos— no deja en negro a la otra, que lo pidió antes de que llegara. Abrir dos veces es abrir una, y cerrar sin
 * haber abierto no hace nada: no hay recuento que se pueda descuadrar.
 *
 * El encuadre se pinta en **una** pantalla, la última que lo pidió y sigue queriéndolo ([current]). **Sin hilos**: lo
 * guarda el cerrojo de `StrengthCameraController`.
 */
internal class ViewfinderOwners {
    /** Los dueños, en el orden en que lo pidieron: el último, al final. */
    private val owners = ArrayList<Any>()

    /** Si queda alguien que lo quiere. */
    val wanted: Boolean
        get() = owners.isNotEmpty()

    /** Quién lo pinta: el último que lo pidió y sigue queriéndolo; null sin ninguno. */
    val current: Any?
        get() = owners.lastOrNull()

    /** [owner] lo quiere, y es ahora el último que lo pidió. */
    fun open(owner: Any) {
        owners.removeAll { it === owner }
        owners += owner
    }

    /** [owner] ya no lo quiere; si era quien lo pintaba, lo pinta el anterior que siga queriéndolo. */
    fun close(owner: Any) {
        owners.removeAll { it === owner }
    }

    /** Nadie lo quiere ya: salir de la sección (`StrengthCameraController.release`). */
    fun clear() {
        owners.clear()
    }
}

/**
 * A quién va la petición de superficie del encuadre ([T], en la app un `SurfaceRequest`): **a una sola pantalla**, la
 * que lo pinta, y las demás ven null. Una petición solo se cumple una vez, y si dos pantallas pintaran la misma, la que
 * se va —su `CameraXViewfinder` sale de la composición— se llevaría la superficie y la otra se quedaría en negro.
 *
 * Cada pantalla tiene su flujo ([flowFor]), **débil por su clave**: una pantalla que ya no existe no se queda aquí, y
 * ningún flujo guarda a quien lo mira. Hilos: todo bajo su propio cerrojo, porque CameraX entrega y cancela peticiones
 * en el hilo principal mientras una pantalla puede estar pidiendo su flujo.
 */
internal class ViewfinderRequests<T : Any> {
    private val flows = WeakHashMap<Any, MutableStateFlow<T?>>()
    private var shownOwner: Any? = null
    private var shownRequest: T? = null

    /** La petición que se pinta ahora, o null. */
    val shown: T?
        get() = synchronized(flows) { shownRequest }

    /** Lo que pinta [owner]: la petición mientras sea la pantalla que lo pinta, y null si no. */
    fun flowFor(owner: Any): StateFlow<T?> = synchronized(flows) {
        flows.getOrPut(owner) { MutableStateFlow(shownRequest.takeIf { shownOwner === owner }) }.asStateFlow()
    }

    /** [request] es lo que pinta [owner], y las demás pantallas, nada. Sustituye a la que hubiera. */
    fun show(
        owner: Any,
        request: T,
    ) {
        publish(owner, request)
    }

    /** Ninguna pantalla pinta nada: sin encuadre, o mientras se graba. */
    fun clear() {
        publish(null, null)
    }

    /** [request] se canceló: si era la que se pintaba, ya nadie pinta nada; si ya la sustituyó otra, no cambia nada. */
    fun forget(request: T) {
        synchronized(flows) {
            if (shownRequest === request) publish(null, null)
        }
    }

    private fun publish(
        owner: Any?,
        request: T?,
    ) {
        synchronized(flows) {
            shownOwner = owner
            shownRequest = request
            flows.forEach { (screen, flow) -> flow.value = request?.takeIf { screen === owner } }
        }
    }
}
