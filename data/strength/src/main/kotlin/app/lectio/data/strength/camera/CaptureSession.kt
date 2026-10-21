package app.lectio.data.strength.camera

import androidx.annotation.MainThread
import androidx.camera.core.Camera
import androidx.camera.core.CameraState
import androidx.camera.core.Preview
import androidx.lifecycle.Observer
import app.lectio.domain.strength.CameraUnavailableException
import app.lectio.domain.strength.CaptureFailure
import app.lectio.domain.strength.RecordListener
import app.lectio.domain.strength.RecordingOutcome
import app.lectio.domain.strength.VideoRequest
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/*
 * Una captura de la frontal, de preparar a parar (fase 12, contrato de la capa B, §4.1, G800): lo que se enlaza en
 * CameraX, el códec y la tubería que escribe. Es el pegamento entre las piezas, y **no tiene test**: Robolectric no
 * tiene cámara ni códec. Se prueba en la tableta; la tubería, que es lo que decide qué se escribe, sí tiene test.
 */

/** Cada captura dice su primer fallo y solo ese (§4.1): quien escucha para con él, y los siguientes no añaden nada. */
internal class FailureOnce(private val emit: (CaptureFailure) -> Unit) {
    private val said = AtomicBoolean(false)

    fun report(failure: CaptureFailure) {
        if (said.compareAndSet(false, true)) emit(failure)
    }
}

/** Lo que enlaza y crea una captura según se prepara, para soltarlo entero aunque se quede a medias. */
internal class CaptureParts(val camera: FrontCamera) {
    val surfaces = EncoderSurfaceProvider(camera.mainExecutor)

    var preview: Preview? = null
        private set

    var bound: Camera? = null
        private set

    /**
     * El códec, en cuanto existe: se apunta **dentro** del bloque de IO que lo crea ([createKept], L3-2), para que
     * [release] lo suelte aunque el plazo de preparar venza mientras se crea.
     */
    var source: CodecFrameSource? = null

    var pipeline: RecordingPipeline? = null

    /**
     * Enlaza el `Preview` de grabar para [request], con el códec como su superficie, y devuelve los fotogramas por
     * segundo fijos que se le pidieron a la cámara ([targetFrameRate]).
     */
    @MainThread
    suspend fun bind(request: VideoRequest): Int {
        val front = camera.frontInfo() ?: throw CameraUnavailableException("la tableta no tiene cámara frontal")
        val frameRate = targetFrameRate(request.fps, front.supportedFrameRateRanges.map { it.lower..it.upper })
        val built = capturePreview(request, frameRate)
        built.setSurfaceProvider(camera.mainExecutor, surfaces)
        preview = built
        bound = camera.bind(built)
        return frameRate.last
    }

    /**
     * Deja de darle superficies a CameraX, desenlaza el `Preview` y espera, con su plazo, a que CameraX suelte la del
     * códec: cerrar la entrada del códec o soltarlo mientras la cámara todavía escribe en ella es un error de la
     * cámara.
     */
    suspend fun detach() {
        withContext(Dispatchers.Main.immediate) {
            surfaces.detach()
            preview?.let(camera::unbind)
        }
        val timeout = CaptureTimings.SURFACE_RELEASE_TIMEOUT_MILLIS
        withTimeoutOrNull(timeout) { surfaces.awaitReleased() }
            ?: strengthWarn("CameraX no soltó la superficie del códec en $timeout ms: se cierra igual")
    }

    /** Lo suelta todo sin escribir nada más. */
    suspend fun release() {
        detach()
        val started = pipeline
        if (started != null) started.abandon() else source?.release()
    }
}

/**
 * Una captura preparada y, desde [begin], grabando. Los errores de la cámara llegan por su `CameraState`: uno
 * **crítico** para la grabación ([CaptureFailure.Camera]); uno recuperable —otra app con la cámara, por ejemplo— solo
 * se apunta, y CameraX la vuelve a abrir: el salto se ve en los PTS del fichero (§4.1).
 */
internal class CaptureSession(
    private val parts: CaptureParts,
    private val pipeline: RecordingPipeline,
    private val source: CodecFrameSource,
    val format: PreparedFormat,
    private val failures: FailureOnce,
) {
    private val observer = Observer<CameraState> { state -> onCameraState(state) }

    @Volatile
    private var cameraFailed = false

    /** Si ya escribe: desde [begin]. */
    @Volatile
    var begun = false
        private set

    @MainThread
    fun observe() {
        parts.bound?.cameraInfo?.cameraState?.observe(parts.camera, observer)
    }

    /**
     * Empieza a escribir en [file] (`RecordingPipeline.begin`). Lanza [CameraUnavailableException] si la cámara ya
     * falló, y `IOException` si no se puede escribir el fichero.
     */
    fun begin(
        file: File,
        header: ByteArray,
        listener: RecordListener,
    ) {
        if (cameraFailed) throw CameraUnavailableException("la cámara frontal falló antes de empezar a grabar")
        pipeline.begin(file, header, listener)
        begun = true
        // Un fallo que llegó mientras empezaba no se dijo: la grabación todavía no existía.
        if (cameraFailed) failures.report(CaptureFailure.Camera)
    }

    fun requestKeyFrame() = source.requestKeyFrame()

    /** Para en orden (§4.1): quita la superficie, espera a que CameraX la suelte y vacía el códec hasta su final. */
    suspend fun finish(): RecordingOutcome = withContext(NonCancellable) {
        withContext(Dispatchers.Main.immediate) { stopObserving() }
        parts.detach()
        pipeline.finish(CaptureTimings.END_OF_STREAM_TIMEOUT_MILLIS)
    }

    /** La suelta sin grabar: una preparada que no llegó a empezar. */
    suspend fun discard() = withContext(NonCancellable) {
        withContext(Dispatchers.Main.immediate) { stopObserving() }
        parts.release()
    }

    @MainThread
    private fun stopObserving() {
        parts.bound?.cameraInfo?.cameraState?.removeObserver(observer)
    }

    private fun onCameraState(state: CameraState) {
        val error = state.error ?: return
        strengthWarn("la cámara frontal está en ${state.type} con el error ${error.code} (${error.type})")
        if (error.type == CameraState.ErrorType.CRITICAL) {
            cameraFailed = true
            if (begun) failures.report(CaptureFailure.Camera)
        }
    }
}

/** Prepara una captura: de la petición a una cámara que da fotogramas al códec, sin escribir nada. */
internal object CaptureStarter {
    /**
     * Enlaza la frontal, configura el códec con el tamaño que pide CameraX y espera su primer fotograma, todo en
     * [CaptureTimings.PREPARE_TIMEOUT_MILLIS] como mucho. Lanza [CameraUnavailableException] si algo falla o no llega a
     * tiempo, y entonces no queda nada enlazado ni abierto.
     */
    suspend fun start(
        camera: FrontCamera,
        request: VideoRequest,
        failures: FailureOnce,
    ): CaptureSession {
        val parts = CaptureParts(camera)
        var session: CaptureSession? = null
        try {
            session = withTimeoutOrNull(CaptureTimings.PREPARE_TIMEOUT_MILLIS) { assemble(parts, request, failures) }
                ?: throw CameraUnavailableException(
                    "la cámara frontal no dio ningún fotograma en ${CaptureTimings.PREPARE_TIMEOUT_MILLIS} ms",
                )
            return session
        } finally {
            if (session == null) withContext(NonCancellable) { parts.release() }
        }
    }

    private suspend fun assemble(
        parts: CaptureParts,
        request: VideoRequest,
        failures: FailureOnce,
    ): CaptureSession {
        val fps = withContext(Dispatchers.Main.immediate) { parts.bind(request) }
        val surfaceRequest = parts.surfaces.awaitRequest()
        val transformation = withContext(Dispatchers.Main.immediate) {
            parts.surfaces.awaitTransformation(surfaceRequest)
        }
        val size = surfaceRequest.resolution
        val source = createKept(Dispatchers.IO, keep = { parts.source = it }) {
            CodecFrameSource.create(EncoderSpec(size.width, size.height, fps, request.bitrateBps))
        }
        val pipeline = RecordingPipeline(source, failures::report, ::strengthWarn, ::openRecording)
        parts.pipeline = pipeline
        withContext(Dispatchers.IO) { source.start(pipeline) }
        withContext(Dispatchers.Main.immediate) { parts.surfaces.attach(source.inputSurface) }
        pipeline.awaitFirstFrame()
        val format = PreparedFormat(
            encodedWidthPx = size.width,
            encodedHeightPx = size.height,
            rotationDegrees = transformation.rotationDegrees,
            mirrored = encodedIsMirrored(transformation.isMirroring),
            fps = source.spec.fps,
            bitrateBps = source.spec.bitrateBps,
        )
        val session = CaptureSession(parts, pipeline, source, format, failures)
        withContext(Dispatchers.Main.immediate) { session.observe() }
        return session
    }

    /** El fichero de la grabación, con su `sync` al disco cada [CaptureTimings.SYNC_EVERY_MILLIS] en otro hilo. */
    private fun openRecording(file: File): RecordingWriter = RecordingWriter.create(file).also { writer ->
        writer.startPeriodicSync(CaptureTimings.SYNC_EVERY_MILLIS) { e ->
            strengthWarn("el sync de la grabación falló: ${e.javaClass.simpleName}")
        }
    }
}

/**
 * Lo que da [create] en [context], **apuntado con [keep] dentro del mismo bloque** (L3-2). `withContext` con otro
 * despachador descarta lo que devuelve su bloque si quien espera se canceló mientras corría —el plazo de preparar que
 * vence con el códec a medio crear—, y lanza la cancelación: apuntarlo al volver dejaría el `MediaCodec`, su superficie
 * y su hilo sin nadie que los suelte, y el codificador ocupado hasta que pase el recolector. Apuntado dentro, el
 * `finally` de quien lo pidió ([CaptureStarter.start]) lo encuentra siempre.
 */
internal suspend fun <T> createKept(
    context: CoroutineContext,
    keep: (T) -> Unit,
    create: () -> T,
): T = withContext(context) { create().also(keep) }
