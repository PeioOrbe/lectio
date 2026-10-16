package app.lectio.data.strength.camera

import android.content.Context
import androidx.annotation.MainThread
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import app.lectio.core.model.CaptureFormat
import app.lectio.core.model.StrengthPreferences
import app.lectio.data.strength.FileRecordingFiles
import app.lectio.domain.strength.CameraUnavailableException
import app.lectio.domain.strength.CaptureFailure
import app.lectio.domain.strength.RecordListener
import app.lectio.domain.strength.RecordingOutcome
import app.lectio.domain.strength.StrengthCamera
import app.lectio.domain.strength.VideoRequest
import app.lectio.domain.strength.lfz.Lfz1
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.FileNotFoundException
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * La cámara frontal de la fuerza (fase 12, contrato de la capa B, §4.1; G743): el encuadre de la pantalla de Fuerza y
 * la grabación de una sesión en `LFZ1`. CameraX 1.6 y no Camera2 a mano, porque la fase 10 reutiliza la captura.
 *
 * **Vive en el proceso, no en una pantalla** (`@Singleton`), con su propio `LifecycleOwner`, en `STARTED` mientras hay
 * encuadre o captura: si la cámara se enlazara a la entrada de la pila de una pantalla, navegar a la de grabación la
 * cerraría. Una cosa a la vez (un `Mutex`): abrir o cerrar el encuadre, preparar, empezar, parar y soltar.
 *
 * Para las pantallas:
 * - [viewfinder]: el `SurfaceRequest` del encuadre, que la pantalla pinta con `CameraXViewfinder`; null sin encuadre,
 *   **también mientras se graba**: un solo `Preview`, cuya superficie es, antes de grabar, el encuadre y, al grabar, la
 *   entrada del códec (§4.1). La pantalla de grabación no enseña la imagen.
 * - [openViewfinder] y [closeViewfinder]: lo que quiere la pantalla de Fuerza. Si se piden mientras se graba, se
 *   apuntan y se cumplen al parar. Abrir lanza [CameraUnavailableException] si no hay frontal o CameraX no deja
 *   enlazarla; cerrar no lanza nunca. **Sin el permiso `CAMERA`** el encuadre sí se enlaza, pero la cámara no se abre
 *   y no llega imagen: lo pide la pantalla antes, y [prepare] lo dice al tocar «Grabar», porque no llega el primer
 *   fotograma.
 *
 * Para `:domain` ([StrengthCamera]):
 * - [prepare] enlaza un `Preview` nuevo para lo pedido —16:9, los fotogramas por segundo fijos—, configura el códec con
 *   el tamaño que da CameraX y espera su primer fotograma, sin escribir nada; si no llega a tiempo, no hay sesión.
 *   Se puede volver a llamar si [begin] no llegó a empezar: suelta la anterior.
 * - [begin] crea el fichero —nunca encima de otro—, escribe la cabecera y graba desde el próximo fotograma clave.
 * - [stop] quita la superficie, espera a que CameraX la suelte, vacía el códec y cierra el fichero; después, el
 *   encuadre otra vez si la pantalla lo quiere.
 * - [failures]: el primer fallo de cada grabación, caliente —quien llega tarde no ve los de antes—. Un error crítico
 *   de la cámara o del códec es [CaptureFailure.Camera]; uno recuperable solo se apunta, y la grabación sigue con un
 *   salto en los PTS. Un fallo al escribir es [CaptureFailure.Storage]. **Nunca para sola**: para quien escucha.
 *
 * **Lo que verifica la tableta y no los tests**: todo el pegamento con CameraX y `MediaCodec` —esta clase,
 * `FrontCamera`, `EncoderSurfaceProvider`, `CodecFrameSource` y `CaptureSession`—, que Robolectric no tiene. Los tests
 * prueban lo que decide qué se escribe —`RecordingPipeline`, con una fuente de fotogramas falsa— y las reglas puras del
 * formato (`CaptureFormats.kt`). **Lo que no cubre**: grabar con la app en segundo plano —sin servicio en primer plano,
 * Android le quita la cámara a una app que no se ve, y la grabación espera a que vuelva—, ni mantener la pantalla
 * encendida, que es de la pantalla de grabación.
 */
// Implementa el puerto entero de la cámara (siete) y el encuadre de la pantalla (dos): partirla separaría el cerrojo
// que ordena las dos cosas, que es lo que impide grabar y enlazar el encuadre a la vez.
@Suppress("TooManyFunctions")
@Singleton
class StrengthCameraController @Inject constructor(
    @ApplicationContext context: Context,
    private val files: FileRecordingFiles,
) : StrengthCamera {
    private val camera = FrontCamera(context)
    private val mutex = Mutex()
    private val mutableViewfinder = MutableStateFlow<SurfaceRequest?>(null)
    private val mutableFailures = MutableSharedFlow<CaptureFailure>(
        extraBufferCapacity = FAILURE_BUFFER,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /** La captura preparada o grabando; null sin ninguna. */
    @Volatile
    private var capture: CaptureSession? = null

    /** Si la pantalla de Fuerza quiere el encuadre; se cumple cuando no hay captura. */
    private var viewfinderWanted = false

    /** El `Preview` del encuadre mientras está enlazado; solo en el hilo principal. */
    private var viewfinderUseCase: Preview? = null

    /** Lo último que se pidió, para que el encuadre tenga el mismo 16:9 y los mismos lados que lo que se graba. */
    private var lastRequest = DEFAULT_REQUEST

    /** El `SurfaceRequest` del encuadre, para `CameraXViewfinder`; null sin encuadre y mientras se graba. */
    val viewfinder: StateFlow<SurfaceRequest?> = mutableViewfinder.asStateFlow()

    override val failures: Flow<CaptureFailure> = mutableFailures.asSharedFlow()

    /**
     * La pantalla de Fuerza quiere el encuadre: se enlaza, o se enlazará al acabar la captura en curso. Lanza
     * [CameraUnavailableException] si no se puede enlazar —sin cámara frontal, o CameraX no arranca o no deja—, y el
     * deseo se queda: otro [openViewfinder] lo reintenta, y al acabar una captura se vuelve a intentar. Con el encuadre
     * ya enlazado no hace nada; para volver a enlazarlo —tras conceder el permiso, por ejemplo—, antes
     * [closeViewfinder].
     */
    suspend fun openViewfinder() {
        mutex.withLock {
            viewfinderWanted = true
            if (capture == null) withContext(Dispatchers.Main.immediate) { showViewfinder() }
        }
    }

    /** La pantalla de Fuerza ya no lo quiere: sin captura, la cámara se cierra. Nunca lanza. */
    suspend fun closeViewfinder() {
        mutex.withLock {
            viewfinderWanted = false
            if (capture == null) settle()
        }
    }

    override suspend fun prepare(request: VideoRequest): CaptureFormat = mutex.withLock {
        check(capture?.begun != true) { "hay una grabación en curso: se para antes de preparar otra" }
        capture?.let { stale ->
            capture = null
            stale.discard()
        }
        lastRequest = request
        withContext(Dispatchers.Main.immediate) { hideViewfinder() }
        var started: CaptureSession? = null
        try {
            started = CaptureStarter.start(camera, request, FailureOnce { mutableFailures.tryEmit(it) })
            capture = started
            started.format.captureFormat()
        } finally {
            if (started == null) withContext(NonCancellable) { settle() }
        }
    }

    override suspend fun begin(
        sessionId: String,
        fileName: String,
        startedAt: Instant,
        listener: RecordListener,
    ): ByteArray = mutex.withLock {
        val prepared = capture?.takeIf { !it.begun }
            ?: throw CameraUnavailableException("no hay ninguna cámara preparada para empezar a grabar")
        val header = Lfz1.encodeHeader(prepared.format.header(sessionId, startedAt))
        var begun = false
        try {
            withContext(Dispatchers.IO) {
                val file = files.fileOf(fileName)
                    ?: throw FileNotFoundException("«$fileName» no es el nombre de una grabación")
                prepared.begin(file, header, listener)
            }
            begun = true
            header
        } finally {
            if (!begun) {
                withContext(NonCancellable) {
                    capture = null
                    prepared.discard()
                    settle()
                }
            }
        }
    }

    override fun requestKeyFrame() {
        capture?.requestKeyFrame()
    }

    override suspend fun stop(): RecordingOutcome = mutex.withLock {
        val recording = checkNotNull(capture?.takeIf { it.begun }) { "no hay ninguna grabación que parar" }
        capture = null
        withContext(NonCancellable) {
            try {
                recording.finish()
            } finally {
                settle()
            }
        }
    }

    /**
     * Suelta la cámara y cierra el encuadre: salir de la sección. Una grabación en curso, si la hubiera, se cierra en
     * orden para que el fichero quede entero, pero la sesión no: eso es de quien para (`StopStrengthSession`).
     */
    override suspend fun release() {
        mutex.withLock {
            viewfinderWanted = false
            val current = capture
            capture = null
            withContext(NonCancellable) {
                try {
                    if (current?.begun == true) current.finish() else current?.discard()
                } finally {
                    settle()
                }
            }
        }
    }

    override suspend fun abandonPrepared() {
        mutex.withLock {
            val prepared = capture?.takeIf { !it.begun } ?: return@withLock
            capture = null
            withContext(NonCancellable) {
                try {
                    prepared.discard()
                } finally {
                    settle()
                }
            }
        }
    }

    /**
     * Sin captura: el encuadre si se quiere y, si no, la cámara suelta. **Nunca lanza**: corre tras una captura o un
     * arranque fallido, y un encuadre que no se deja enlazar se apunta y [viewfinder] sigue en null.
     */
    private suspend fun settle() {
        withContext(Dispatchers.Main.immediate) {
            if (viewfinderWanted) {
                try {
                    showViewfinder()
                } catch (e: CameraUnavailableException) {
                    strengthWarn("sin encuadre: ${e.message}")
                }
            } else {
                hideViewfinder()
                camera.idle()
            }
        }
    }

    /**
     * Enlaza el encuadre si no lo está. Lanza [CameraUnavailableException] si la frontal no se deja, y entonces no
     * queda nada enlazado.
     */
    @MainThread
    private suspend fun showViewfinder() {
        if (viewfinderUseCase != null) return
        val preview = viewfinderPreview(lastRequest)
        preview.setSurfaceProvider(camera.mainExecutor) { request ->
            // Una petición de un encuadre que ya se quitó no se enseña.
            if (viewfinderUseCase !== preview) {
                request.willNotProvideSurface()
            } else {
                mutableViewfinder.value = request
                request.addRequestCancellationListener(camera.mainExecutor) {
                    mutableViewfinder.compareAndSet(request, null)
                }
            }
        }
        viewfinderUseCase = preview
        var bound = false
        try {
            camera.bind(preview)
            bound = true
        } finally {
            if (!bound) {
                viewfinderUseCase = null
                camera.idle()
            }
        }
    }

    @MainThread
    private fun hideViewfinder() {
        mutableViewfinder.value = null
        viewfinderUseCase?.let(camera::unbind)
        viewfinderUseCase = null
    }

    private companion object {
        /** Los fallos que caben sin que nadie escuche a tiempo; con uno por grabación, sobra. */
        const val FAILURE_BUFFER = 8

        /** Lo que piden los ajustes de fábrica, para el encuadre antes de la primera grabación. */
        val DEFAULT_REQUEST = StrengthPreferences().let { defaults ->
            VideoRequest(
                longSidePx = defaults.videoLongSidePx,
                shortSidePx = defaults.videoShortSidePx,
                fps = defaults.videoFps,
                bitrateBps = defaults.videoBitrateBps,
            )
        }
    }
}
