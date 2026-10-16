package app.lectio.data.strength.camera

import android.content.Context
import android.util.Range
import android.util.Size
import androidx.annotation.MainThread
import androidx.camera.core.Camera
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import app.lectio.domain.strength.CameraUnavailableException
import app.lectio.domain.strength.VideoRequest
import com.google.common.util.concurrent.ListenableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * La cámara frontal de CameraX con **su propio `LifecycleOwner`** (fase 12, contrato de la capa B, §4.1, G743): en
 * `STARTED` mientras haya encuadre o captura y en `CREATED` el resto del tiempo, sin pasar nunca por `DESTROYED`,
 * porque vive lo que el proceso. Si la cámara se enlazara al de una pantalla, navegar a la de grabación la cerraría.
 *
 * Todo en el hilo principal, que es donde CameraX pide enlazar y donde `LifecycleRegistry` exige que se le mueva.
 * **Sin test, a propósito**: Robolectric no tiene cámara. Se prueba en la tableta.
 */
internal class FrontCamera(private val context: Context) : LifecycleOwner {
    private val registry = LifecycleRegistry(this)
    private var provider: ProcessCameraProvider? = null

    /** El hilo principal como ejecutor: es donde CameraX llama a quien le da superficies y donde se le pide todo. */
    val mainExecutor: Executor = ContextCompat.getMainExecutor(context)

    override val lifecycle: Lifecycle
        get() = registry

    /** El proveedor de CameraX, que se inicia una vez por proceso. Lanza [CameraUnavailableException] si no arranca. */
    @MainThread
    suspend fun provider(): ProcessCameraProvider {
        provider?.let { return it }
        val started = ProcessCameraProvider.getInstance(context).awaitOn(mainExecutor)
        provider = started
        return started
    }

    /** La cámara que enlaza [bind], la primera frontal; null si la tableta no tiene. */
    @MainThread
    suspend fun frontInfo(): CameraInfo? =
        CameraSelector.DEFAULT_FRONT_CAMERA.filter(provider().availableCameraInfos).firstOrNull()

    /**
     * Enlaza [preview] a la frontal, con el dueño en `STARTED`. Lanza [CameraUnavailableException] si no hay frontal o
     * CameraX no deja enlazar.
     */
    @MainThread
    suspend fun bind(preview: Preview): Camera {
        val cameraProvider = provider()
        registry.currentState = Lifecycle.State.STARTED
        return try {
            cameraProvider.bindToLifecycle(this, CameraSelector.DEFAULT_FRONT_CAMERA, preview)
        } catch (e: IllegalArgumentException) {
            throw CameraUnavailableException("la tableta no tiene cámara frontal", e)
        } catch (e: IllegalStateException) {
            throw CameraUnavailableException("CameraX no deja enlazar la cámara frontal", e)
        }
    }

    @MainThread
    fun unbind(preview: Preview) {
        provider?.unbind(preview)
    }

    /** Nada enlazado y el dueño en `CREATED`: la cámara se cierra. */
    @MainThread
    fun idle() {
        provider?.unbindAll()
        registry.currentState = Lifecycle.State.CREATED
    }
}

/**
 * El `Preview` que graba (contrato §4.1): 16:9, lo más cerca de los lados pedidos —el largo y el corto, en el sistema
 * del sensor, que es apaisado— y con los fotogramas por segundo fijos de [frameRate] ([targetFrameRate]).
 */
internal fun capturePreview(
    request: VideoRequest,
    frameRate: IntRange,
): Preview = Preview.Builder()
    .setResolutionSelector(resolutionFor(request))
    .setTargetFrameRate(Range(frameRate.first, frameRate.last))
    .build()

/**
 * El `Preview` del encuadre: el mismo 16:9 y los mismos lados que el de grabar, para que lo que se ve antes de grabar
 * sea lo que se va a grabar; sin fotogramas por segundo fijos, que al encuadre no le hacen falta.
 */
internal fun viewfinderPreview(request: VideoRequest): Preview = Preview.Builder()
    .setResolutionSelector(resolutionFor(request))
    .build()

private fun resolutionFor(request: VideoRequest): ResolutionSelector = ResolutionSelector.Builder()
    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
    .setResolutionStrategy(
        ResolutionStrategy(
            Size(request.longSidePx, request.shortSidePx),
            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
        ),
    )
    .build()

/** Espera un `ListenableFuture` de CameraX sin cancelarlo: el del proveedor es de todo el proceso. */
private suspend fun <T> ListenableFuture<T>.awaitOn(executor: Executor): T = suspendCancellableCoroutine { waiting ->
    addListener(
        {
            try {
                waiting.resume(get())
            } catch (e: ExecutionException) {
                waiting.resumeWithException(CameraUnavailableException("CameraX no arranca", e.cause ?: e))
            }
        },
        executor,
    )
}
