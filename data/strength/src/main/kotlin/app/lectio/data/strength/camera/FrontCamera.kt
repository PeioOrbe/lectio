package app.lectio.data.strength.camera

import android.content.Context
import android.util.Range
import android.util.Size
import androidx.annotation.MainThread
import androidx.camera.core.Camera
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.UseCase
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
 * La cámara frontal de CameraX con **su propio `LifecycleOwner`** (fase 12, contrato de la capa B, §4.1, G800): en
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
     * Enlaza [useCase] a la frontal, junto a lo que ya esté enlazado, con el dueño en `STARTED`: el `Preview` del
     * encuadre o el de grabar, o la lectura del color (capa E), que va con el del encuadre. Lanza
     * [CameraUnavailableException] si no hay frontal o CameraX no deja enlazar —tampoco esa combinación—, y entonces no
     * enlaza nada.
     */
    @MainThread
    suspend fun bind(useCase: UseCase): Camera {
        val cameraProvider = provider()
        registry.currentState = Lifecycle.State.STARTED
        return try {
            cameraProvider.bindToLifecycle(this, CameraSelector.DEFAULT_FRONT_CAMERA, useCase)
        } catch (e: IllegalArgumentException) {
            throw CameraUnavailableException("la tableta no tiene cámara frontal", e)
        } catch (e: IllegalStateException) {
            throw CameraUnavailableException("CameraX no deja enlazar la cámara frontal", e)
        }
    }

    @MainThread
    fun unbind(useCase: UseCase) {
        provider?.unbind(useCase)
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
    .setResolutionSelector(resolutionFor(request.longSidePx, request.shortSidePx))
    .setTargetFrameRate(Range(frameRate.first, frameRate.last))
    .build()

/**
 * El `Preview` del encuadre: el mismo 16:9 y los mismos lados que el de grabar, para que lo que se ve antes de grabar
 * sea lo que se va a grabar; sin fotogramas por segundo fijos, que al encuadre no le hacen falta.
 */
internal fun viewfinderPreview(request: VideoRequest): Preview = Preview.Builder()
    .setResolutionSelector(resolutionFor(request.longSidePx, request.shortSidePx))
    .build()

/**
 * La lectura del color de un disco (capa E, G826): a 16:9 como el encuadre —así ven lo mismo y su recuadro central es
 * el que pinta la pantalla (`ColorSampleBox`)—, pequeña, en `YUV_420_888` y con solo el último fotograma, que para una
 * media de unos miles de píxeles no hace falta más. Solo se enlaza mientras se lee, junto al encuadre.
 */
internal fun colorAnalysis(): ImageAnalysis = ImageAnalysis.Builder()
    .setResolutionSelector(resolutionFor(COLOR_LONG_SIDE_PX, COLOR_SHORT_SIDE_PX))
    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
    .build()

/** Los lados que se le piden a la lectura del color 🟦: con el recuadro de `ColorSampleBox`, unos 2.900 píxeles. */
private const val COLOR_LONG_SIDE_PX = 640
private const val COLOR_SHORT_SIDE_PX = 360

private fun resolutionFor(
    longSidePx: Int,
    shortSidePx: Int,
): ResolutionSelector = ResolutionSelector.Builder()
    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
    .setResolutionStrategy(
        ResolutionStrategy(
            Size(longSidePx, shortSidePx),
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
