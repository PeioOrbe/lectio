package app.lectio.data.strength.camera

import android.view.Surface
import androidx.annotation.MainThread
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import java.util.concurrent.Executor
import kotlinx.coroutines.CompletableDeferred

/**
 * El `SurfaceProvider` del `Preview` que graba (fase 12, contrato de la capa B, §4.1): a CameraX le da la superficie de
 * entrada del códec. Todo en el hilo principal, que es donde CameraX lo llama.
 *
 * - **La primera petición espera al códec** ([awaitRequest], [attach]): su `SurfaceRequest.resolution` es el tamaño
 *   con que se configura, así que el códec no puede existir antes que ella.
 * - **Si CameraX pide otra superficie a mitad** —lo hace cuando rehace su sesión—, se le da **la misma**: el códec
 *   sigue siendo el de la grabación, y otra superficie sería otro códec y otro fichero.
 * - **Al parar**, [detach] deja de dar superficies y [awaitReleased] espera a que CameraX suelte la última que se le
 *   dio: es lo que hay que esperar antes de cerrar la entrada del códec.
 *
 * **Sin test, a propósito**: Robolectric no tiene cámara. Se prueba en la tableta.
 */
internal class EncoderSurfaceProvider(private val mainExecutor: Executor) : Preview.SurfaceProvider {
    private val firstRequest = CompletableDeferred<SurfaceRequest>()

    /** Las peticiones que llegaron antes que el códec, la primera incluida: esperan a [attach] o a [detach]. */
    private val waiting = mutableListOf<SurfaceRequest>()
    private var surface: Surface? = null
    private var detached = false

    /** Lo que CameraX dirá al soltar la última superficie que se le dio; ya completo si no se le dio ninguna. */
    @Volatile
    private var lastRelease = CompletableDeferred(Unit)

    override fun onSurfaceRequested(request: SurfaceRequest) {
        val current = surface
        when {
            detached -> request.willNotProvideSurface()
            current != null -> provide(request, current)
            else -> {
                waiting += request
                firstRequest.complete(request)
            }
        }
    }

    /** La primera petición de superficie de CameraX, la que fija el tamaño del códec. */
    suspend fun awaitRequest(): SurfaceRequest = firstRequest.await()

    /** El giro y el espejo de [request], en cuanto CameraX los dice; los que cambien después no cambian nada. */
    @MainThread
    suspend fun awaitTransformation(request: SurfaceRequest): SurfaceRequest.TransformationInfo {
        val first = CompletableDeferred<SurfaceRequest.TransformationInfo>()
        request.setTransformationInfoListener(mainExecutor) { info -> first.complete(info) }
        return first.await()
    }

    /** Da [codecSurface] a la primera petición y a las que llegaron mientras se configuraba el códec. */
    @MainThread
    fun attach(codecSurface: Surface) {
        if (detached) return
        surface = codecSurface
        waiting.forEach { provide(it, codecSurface) }
        waiting.clear()
    }

    /**
     * No da más superficies: las que esperaban al códec —también la primera, si no llegó a tenerlo— y las que lleguen
     * desde ahora, sin superficie.
     */
    @MainThread
    fun detach() {
        detached = true
        surface = null
        waiting.forEach { it.willNotProvideSurface() }
        waiting.clear()
    }

    /** Espera a que CameraX suelte la última superficie que se le dio. */
    suspend fun awaitReleased() = lastRelease.await()

    private fun provide(
        request: SurfaceRequest,
        codecSurface: Surface,
    ) {
        val released = CompletableDeferred<Unit>()
        lastRelease = released
        request.provideSurface(codecSurface, mainExecutor) { result ->
            if (result.resultCode == SurfaceRequest.Result.RESULT_INVALID_SURFACE) {
                strengthWarn("CameraX no pudo usar la superficie del códec")
            }
            released.complete(Unit)
        }
    }
}
