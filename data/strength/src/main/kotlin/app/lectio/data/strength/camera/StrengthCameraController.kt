package app.lectio.data.strength.camera

import android.content.Context
import androidx.annotation.MainThread
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import app.lectio.core.model.CaptureFormat
import app.lectio.core.model.StrengthPreferences
import app.lectio.data.strength.FileRecordingFiles
import app.lectio.domain.strength.BarRig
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
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * La cámara frontal de la fuerza (fase 12, contrato de la capa B, §4.1; G743): el encuadre de las pantallas de Fuerza y
 * de los discos, la lectura del color de un disco (capa E, G769) y la grabación de una sesión en `LFZ1`. CameraX 1.6 y
 * no Camera2 a mano, porque la fase 10 reutiliza la captura.
 *
 * **Vive en el proceso, no en una pantalla** (`@Singleton`), con su propio `LifecycleOwner`, en `STARTED` mientras hay
 * encuadre o captura: si la cámara se enlazara a la entrada de la pila de una pantalla, navegar a la de grabación la
 * cerraría. Una cosa a la vez (un `Mutex`): abrir o cerrar el encuadre, leer un color, preparar, empezar, parar y
 * soltar.
 *
 * Para las pantallas:
 * - [openViewfinder] y [closeViewfinder], **con su dueño** (capa E, G769): cada pantalla que lo quiere lo pide en su
 *   nombre, y el encuadre está mientras quede alguna que lo quiera ([ViewfinderOwners]). Con un solo deseo para todas,
 *   el `close` tardío de Fuerza —que se pausa cuando se abre encima la de los discos— dejaba en negro a la que lo
 *   acababa de pedir. Si se piden mientras se graba, se apuntan y se cumplen al parar. Abrir lanza
 *   [CameraUnavailableException] si no hay frontal o CameraX no deja enlazarla; cerrar no lanza nunca. **Sin el permiso
 *   `CAMERA`** el encuadre sí se enlaza, pero la cámara no se abre y no llega imagen: lo pide la pantalla antes, y
 *   [prepare] lo dice al tocar «Grabar», porque no llega el primer fotograma.
 * - [viewfinderFor]: el `SurfaceRequest` del encuadre que pinta cada pantalla con `CameraXViewfinder`, **solo para la
 *   última que lo pidió** y null para las demás, sin encuadre y **también mientras se graba**: un solo `Preview`, cuya
 *   superficie es, antes de grabar, el encuadre y, al grabar, la entrada del códec (§4.1). Un `SurfaceRequest` solo se
 *   cumple una vez, y con dos pantallas pintando el mismo, la que se va se llevaría la superficie y dejaría a la otra
 *   en negro: al pasar a otra pantalla, CameraX manda uno nuevo para ella, sin desenlazar la cámara.
 * - [sampleColor] (el puerto `ColorSampler`): el color medio del recuadro central (`ColorSampleBox`), con una lectura
 *   —un `ImageAnalysis`— que se enlaza junto al encuadre **solo mientras se lee** y se quita al acabar, al soltar el
 *   encuadre y antes de preparar una grabación: **nunca está enlazada con el `Preview` del códec**, porque las dos
 *   cosas van bajo el mismo cerrojo y [prepare] quita el encuadre, con su lectura, antes de enlazar nada.
 *
 * Para `:domain` ([StrengthCamera]):
 * - [prepare] enlaza un `Preview` nuevo para lo pedido —16:9, los fotogramas por segundo fijos—, configura el códec con
 *   el tamaño que da CameraX y espera su primer fotograma, sin escribir nada; si no llega a tiempo, no hay sesión.
 *   Se puede volver a llamar si [begin] no llegó a empezar: suelta la anterior.
 * - [begin] crea el fichero —nunca encima de otro—, escribe la cabecera y graba desde el próximo fotograma clave.
 * - [stop] quita la superficie, espera a que CameraX la suelte, vacía el códec y cierra el fichero; después, el
 *   encuadre otra vez si alguna pantalla lo quiere.
 * - [failures]: el primer fallo de cada grabación, caliente —quien llega tarde no ve los de antes—. Un error crítico
 *   de la cámara o del códec es [CaptureFailure.Camera]; uno recuperable solo se apunta, y la grabación sigue con un
 *   salto en los PTS. Un fallo al escribir es [CaptureFailure.Storage]. **Nunca para sola**: para quien escucha.
 *
 * **Lo que verifica la tableta y no los tests**: todo el pegamento con CameraX y `MediaCodec` —esta clase,
 * `FrontCamera`, `ColorReading`, `EncoderSurfaceProvider`, `CodecFrameSource` y `CaptureSession`—, que Robolectric no
 * tiene. Los tests prueban lo que decide qué se escribe —`RecordingPipeline`, con una fuente de fotogramas falsa—, las
 * reglas puras del formato (`CaptureFormats.kt`) y, de la capa E, los dueños del encuadre y a quién va su petición
 * (`ViewfinderOwners.kt`), y el recuadro del color y su media (`ColorSampling.kt`); que CameraX mande una petición
 * nueva al pasar de una pantalla a otra, no. **Lo que no cubre**: grabar con la app en segundo plano —sin servicio en
 * primer plano, Android le quita la cámara a una app que no se ve, y la grabación espera a que vuelva—, ni mantener la
 * pantalla encendida, que es de la pantalla de grabación.
 */
// Implementa el puerto entero de la cámara (siete), el encuadre de las pantallas y la lectura del color, que es el
// puerto `ColorSampler` (`StrengthCaptureModule`): partirla separaría el cerrojo que ordena las tres cosas, que es lo
// que impide grabar, leer un color y enlazar el encuadre a la vez.
@Suppress("TooManyFunctions")
@Singleton
class StrengthCameraController @Inject constructor(
    @ApplicationContext context: Context,
    private val files: FileRecordingFiles,
) : StrengthCamera {
    private val camera = FrontCamera(context)
    private val mutex = Mutex()
    private val mutableFailures = MutableSharedFlow<CaptureFailure>(
        extraBufferCapacity = FAILURE_BUFFER,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /** La captura preparada o grabando; null sin ninguna. */
    @Volatile
    private var capture: CaptureSession? = null

    /** Las pantallas que quieren el encuadre; se cumple cuando no hay captura. Bajo el cerrojo. */
    private val owners = ViewfinderOwners()

    /** A qué pantalla va el `SurfaceRequest` del encuadre ([viewfinderFor]): a la que lo pinta, y a ninguna más. */
    private val requests = ViewfinderRequests<SurfaceRequest>()

    /** El `Preview` del encuadre mientras está enlazado; solo en el hilo principal. */
    private var viewfinderUseCase: Preview? = null

    /** La pantalla a la que el `Preview` del encuadre da ahora sus fotogramas; solo en el hilo principal. */
    private var viewfinderOwner: Any? = null

    /** La lectura del color mientras está enlazada ([sampleColor]); solo en el hilo principal. */
    private var analysisUseCase: ImageAnalysis? = null

    /** Lo último que se pidió, para que el encuadre tenga el mismo 16:9 y los mismos lados que lo que se graba. */
    private var lastRequest = DEFAULT_REQUEST

    override val failures: Flow<CaptureFailure> = mutableFailures.asSharedFlow()

    /**
     * Lo que pinta [owner] con `CameraXViewfinder`: el `SurfaceRequest` del encuadre mientras es la última pantalla que
     * lo pidió y lo sigue queriendo ([ViewfinderOwners.current]); null si no, sin encuadre y mientras se graba. Al
     * dejar de ser la última —otra lo pide, o la que lo era lo suelta—, la que pasa a pintarlo recibe uno nuevo.
     */
    fun viewfinderFor(owner: Any): StateFlow<SurfaceRequest?> = requests.flowFor(owner)

    /**
     * [owner] quiere el encuadre —cualquier objeto, comparado por su identidad: la pantalla que lo pide— y es ahora la
     * última que lo pidió: se enlaza para ella, o se le pasa si ya estaba enlazado para otra, o se enlazará al acabar
     * la captura en curso. Lanza [CameraUnavailableException] si no se puede enlazar —sin cámara frontal, o CameraX no
     * arranca o no deja—, y el deseo se queda: otro [openViewfinder] lo reintenta, y al acabar una captura se vuelve a
     * intentar. Enlazado ya para ella, no hace nada; para volver a enlazarlo —tras conceder el permiso, por ejemplo—,
     * antes [closeViewfinder] de todos sus dueños.
     */
    suspend fun openViewfinder(owner: Any) {
        mutex.withLock {
            owners.open(owner)
            if (capture == null) withContext(Dispatchers.Main.immediate) { showViewfinder() }
        }
    }

    /**
     * [owner] ya no lo quiere: sin nadie más que lo quiera y sin captura, la cámara se cierra; si queda alguien, el
     * encuadre sigue, y si [owner] era quien lo pintaba, pasa a la anterior que lo siga queriendo. Cerrar en nombre de
     * quien no lo había abierto no cambia nada. Nunca lanza.
     */
    suspend fun closeViewfinder(owner: Any) {
        mutex.withLock {
            owners.close(owner)
            if (capture == null) settle()
        }
    }

    /**
     * «Leer el color» (capa E, G769), el puerto `ColorSampler`: el color medio, en ARGB opaco, del recuadro central del
     * encuadre (`ColorSampleBox`, que dice cómo se casa con el que pinta la pantalla), de unos fotogramas tomados
     * cuando la exposición ya ha vuelto ([ColorSampleTimings]). Enlaza la lectura junto al encuadre, espera el color
     * como mucho [ColorSampleTimings.TIMEOUT_MILLIS] y la quita, pase lo que pase.
     *
     * null si no hay encuadre enlazado —ninguna pantalla lo quiere, o se está grabando—, si CameraX no deja enlazar la
     * lectura o si la cámara no da imagen a tiempo (sin permiso, por ejemplo). Ocupa el cerrojo mientras lee: abrir o
     * cerrar el encuadre y preparar una grabación esperan, como mucho, ese plazo.
     */
    suspend fun sampleColor(): Int? = mutex.withLock {
        val reading = if (capture == null) withContext(Dispatchers.Main.immediate) { startColorReading() } else null
        reading?.let { open ->
            try {
                withTimeoutOrNull(ColorSampleTimings.TIMEOUT_MILLIS) { open.color.await() }
            } finally {
                withContext(NonCancellable + Dispatchers.Main.immediate) { stopColorReading(open) }
            }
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
        rig: BarRig,
        listener: RecordListener,
    ): ByteArray = mutex.withLock {
        val prepared = capture?.takeIf { !it.begun }
            ?: throw CameraUnavailableException("no hay ninguna cámara preparada para empezar a grabar")
        val header = Lfz1.encodeHeader(prepared.format.header(sessionId, startedAt, rig))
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
     * Suelta la cámara y cierra el encuadre para todos sus dueños: salir de la sección. Una grabación en curso, si la
     * hubiera, se cierra en orden para que el fichero quede entero, pero la sesión no: eso es de quien para
     * (`StopStrengthSession`).
     */
    override suspend fun release() {
        mutex.withLock {
            owners.clear()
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
     * Sin captura: el encuadre para quien lo pinte, si alguien lo quiere, y si no, la cámara suelta. **Nunca lanza**:
     * corre tras una captura o un arranque fallido, y un encuadre que no se deja enlazar se apunta y nadie lo pinta.
     */
    private suspend fun settle() {
        withContext(Dispatchers.Main.immediate) {
            if (owners.wanted) {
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
     * El encuadre para la última pantalla que lo pidió ([ViewfinderOwners.current]): enlazado ya para ella, nada;
     * enlazado para otra, se le pasa ([offerFrames]); sin enlazar, se enlaza. Lanza [CameraUnavailableException] si la
     * frontal no se deja, y entonces no queda nada enlazado.
     */
    @MainThread
    private suspend fun showViewfinder() {
        val owner = owners.current ?: return
        val bound = viewfinderUseCase
        if (bound != null) {
            if (viewfinderOwner !== owner) offerFrames(bound, owner)
            return
        }
        val preview = viewfinderPreview(lastRequest)
        viewfinderUseCase = preview
        offerFrames(preview, owner)
        var done = false
        try {
            camera.bind(preview)
            done = true
        } finally {
            if (!done) {
                viewfinderUseCase = null
                viewfinderOwner = null
                camera.idle()
            }
        }
    }

    /**
     * Los fotogramas de [preview], para [owner]. Con el `Preview` ya enlazado, ponerle el proveedor de superficies hace
     * que CameraX cancele la petición que había y mande otra (`Preview.setSurfaceProvider`, CameraX 1.6): así pasa de
     * una pantalla a otra sin desenlazar la cámara, y la que lo deja ya no tiene nada que pintar.
     */
    @MainThread
    private fun offerFrames(
        preview: Preview,
        owner: Any,
    ) {
        viewfinderOwner = owner
        preview.setSurfaceProvider(camera.mainExecutor) { request ->
            // Una petición de un encuadre que ya se quitó, o que ya es de otra pantalla, no se enseña. Enlazar o quitar
            // la lectura del color puede traer otra para la misma pantalla: esa sí, y sustituye a la anterior.
            if (viewfinderUseCase !== preview || viewfinderOwner !== owner) {
                request.willNotProvideSurface()
            } else {
                requests.show(owner, request)
                request.addRequestCancellationListener(camera.mainExecutor) { requests.forget(request) }
            }
        }
    }

    /** Quita el encuadre y, con él, la lectura del color si la hubiera. */
    @MainThread
    private fun hideViewfinder() {
        requests.clear()
        analysisUseCase?.let(camera::unbind)
        analysisUseCase = null
        viewfinderUseCase?.let(camera::unbind)
        viewfinderUseCase = null
        viewfinderOwner = null
    }

    /**
     * Enlaza una lectura del color junto al encuadre, si el encuadre está enlazado; null si no lo está o si CameraX no
     * deja enlazarla, y entonces no queda enlazado nada de más.
     */
    @MainThread
    private suspend fun startColorReading(): ColorReading? {
        if (viewfinderUseCase == null) return null
        val reading = ColorReading(colorAnalysis(), requests.shown?.resolution)
        reading.listen()
        analysisUseCase = reading.analysis
        var bound = false
        try {
            camera.bind(reading.analysis)
            bound = true
        } catch (e: CameraUnavailableException) {
            strengthWarn("sin lectura del color: ${e.message}")
        } finally {
            if (!bound) stopColorReading(reading)
        }
        return reading.takeIf { bound }
    }

    /** Quita la lectura, si sigue enlazada, y suelta su hilo. */
    @MainThread
    private fun stopColorReading(reading: ColorReading) {
        reading.stop()
        if (analysisUseCase === reading.analysis) {
            camera.unbind(reading.analysis)
            analysisUseCase = null
        }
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
