package app.lectio.data.strength.camera

import app.lectio.domain.strength.CameraUnavailableException
import app.lectio.domain.strength.CaptureFailure
import app.lectio.domain.strength.RecordListener
import app.lectio.domain.strength.RecordingOutcome
import app.lectio.domain.strength.lfz.Lfz1
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * La tubería de una grabación (fase 12, contrato de la capa B, §4.1, G741 y G743): de lo que saca el códec a un
 * fichero `LFZ1` y a quien escucha. Es la parte de la captura que **no** sabe de CameraX ni de `MediaCodec`, y por eso
 * la que tiene tests (`RecordingPipelineTest`, con una fuente falsa); el pegamento con la cámara y el códec
 * ([CodecFrameSource], `StrengthCameraController`) se prueba en la tableta.
 *
 * - **Antes de [begin] no se escribe nada**: el códec ya codifica —la cámara está preparada—, y de lo que saca solo se
 *   guarda la última configuración (SPS y PPS), que el códec da una vez al arrancar y hace falta delante del primer
 *   fotograma. Si el proceso muere entre preparar y empezar, no queda fichero.
 * - **[begin] escribe la cabecera** y pide un fotograma clave; hasta que llega, los fotogramas se tiran. Ese primero es
 *   **PTS₀**: su `ptsMicros` es 0 y el de cada uno de los siguientes, `presentationTimeUs − PTS₀` (G719). Delante de él
 *   va la configuración, así que lo escrito se puede decodificar desde el principio.
 * - **Cada registro, primero al fichero y después a quien escucha**, con los mismos bytes: el directo no retrasa nunca
 *   el fichero, y lo que va por el WebSocket es lo que ya está escrito. Lo que lanza quien escucha se apunta y no para
 *   nada: la grabación no depende de la red.
 * - **Un fallo al escribir** para la escritura y se dice como [CaptureFailure.Storage]; desde ahí, ni fichero ni
 *   oyente, para que el PC no tenga nada que la tableta no tenga. Uno del códec es [CaptureFailure.Camera]: el códec es
 *   parte de la captura, y sin él no hay más fotogramas.
 * - **[finish] vacía el códec hasta su final** y da las cuentas de lo escrito: la duración es el `ptsMicros` del último
 *   fotograma (null sin ninguno), los registros no cuentan la cabecera y los bytes sí.
 *
 * Lo que no hace: no escribe registros vacíos (`protocol.md` §1.3), no mira el orden de los PTS —sin fotogramas B salen
 * en orden, y el lector tampoco lo mira— y no reintenta nada.
 */
internal class RecordingPipeline(
    private val source: EncodedFrameSource,
    /** Cómo se dice un fallo: el `failures` de la cámara, que solo dice el primero. */
    private val report: (CaptureFailure) -> Unit,
    private val log: (String) -> Unit = {},
    /**
     * Cómo se abre el fichero: en la app, con su `sync` periódico ([RecordingWriter.startPeriodicSync]); en los
     * tests, sin él, o uno que falla cuando se le dice.
     */
    private val openWriter: (File) -> RecordingWriter = { file -> RecordingWriter.create(file) },
) : EncodedFrameSink {
    private val lock = Any()
    private val firstFrame = CompletableDeferred<Unit>()
    private val ended = CompletableDeferred<Unit>()
    private var state = State.IDLE
    private var latestConfig: ByteArray? = null
    private var writer: RecordingWriter? = null
    private var listener: RecordListener? = null
    private var firstPresentationUs = 0L
    private var lastFramePtsMicros: Long? = null
    private var codecFailed = false

    /**
     * Vuelve con el primer fotograma que saque el códec, se escriba o no: la cámara da imagen. Lanza
     * [CameraUnavailableException] si el códec falla antes.
     */
    suspend fun awaitFirstFrame() = firstFrame.await()

    /**
     * Crea [file], escribe [header] y deja la tubería esperando el próximo fotograma clave, que pide. Lanza
     * `IOException` si no puede crear el fichero o escribir la cabecera —nunca escribe encima de otro—, y
     * [CameraUnavailableException] si el códec ya había fallado. Si lanza, no queda nada abierto.
     */
    fun begin(
        file: File,
        header: ByteArray,
        listener: RecordListener,
    ) {
        synchronized(lock) {
            check(state == State.IDLE) { "esta grabación ya había empezado" }
            if (codecFailed) throw CameraUnavailableException("el códec dejó de codificar antes de empezar a grabar")
            val opened = openWriter(file)
            try {
                opened.write(header, isRecord = false)
            } catch (e: IOException) {
                runCatching { opened.close() }
                throw e
            }
            writer = opened
            this.listener = listener
            state = State.ARMED
        }
        source.requestKeyFrame()
    }

    /**
     * Cierra la entrada del códec, espera su final como mucho [endOfStreamTimeoutMillis] —lo que salga mientras tanto
     * se escribe—, cierra el fichero, suelta el códec y da las cuentas. Un códec que no da su final no deja la parada
     * colgada: se cierra con lo que había escrito.
     */
    suspend fun finish(endOfStreamTimeoutMillis: Long): RecordingOutcome {
        source.signalEndOfStream()
        val drained = withTimeoutOrNull(endOfStreamTimeoutMillis) { ended.await() } != null
        if (!drained) log("el códec no dio su final en $endOfStreamTimeoutMillis ms: se cierra con lo escrito")
        val outcome = synchronized(lock) {
            val out = checkNotNull(writer) { "parar una grabación que no empezó" }
            state = State.FINISHED
            try {
                out.close()
            } catch (e: IOException) {
                log("el último sync de la grabación falló: ${e.javaClass.simpleName}")
            }
            RecordingOutcome(lastFramePtsMicros, out.records, out.bytes, out.sha256())
        }
        source.release()
        return outcome
    }

    /** Suelta el códec sin escribir nada más: una cámara preparada que no llegó a grabar, o que falló al empezar. */
    fun abandon() {
        synchronized(lock) {
            state = State.FINISHED
            writer?.let { runCatching { it.close() } }
        }
        source.release()
    }

    override fun onConfig(payload: ByteArray) {
        if (payload.isEmpty()) return
        synchronized(lock) {
            latestConfig = payload
            // Una configuración nueva a mitad de la grabación se escribe en su sitio: lo que sigue la usa.
            if (state == State.WRITING) append(Lfz1.KIND_CONFIG, payload, isKeyFrame = false, ptsMicros = 0)
        }
    }

    override fun onFrame(
        payload: ByteArray,
        presentationTimeUs: Long,
        isKeyFrame: Boolean,
    ) {
        firstFrame.complete(Unit)
        if (payload.isEmpty()) return
        synchronized(lock) {
            when {
                state == State.WRITING -> {
                    append(Lfz1.KIND_FRAME, payload, isKeyFrame, ptsMicros = presentationTimeUs - firstPresentationUs)
                }
                state == State.ARMED && isKeyFrame -> start(payload, presentationTimeUs)
                // Antes de empezar, esperando el fotograma clave, tras un fallo o ya parada: se tira.
                else -> Unit
            }
        }
    }

    override fun onEndOfStream() {
        ended.complete(Unit)
    }

    override fun onCodecFailure() {
        synchronized(lock) {
            codecFailed = true
            if (state == State.ARMED || state == State.WRITING) {
                state = State.FAILED
                report(CaptureFailure.Camera)
            }
        }
        firstFrame.completeExceptionally(CameraUnavailableException("el códec dejó de codificar"))
        ended.complete(Unit)
    }

    /** El fotograma clave que abre la grabación: PTS₀, con la configuración delante. */
    private fun start(
        keyFrame: ByteArray,
        presentationTimeUs: Long,
    ) {
        firstPresentationUs = presentationTimeUs
        state = State.WRITING
        latestConfig?.let { config -> append(Lfz1.KIND_CONFIG, config, isKeyFrame = false, ptsMicros = 0) }
        if (state == State.WRITING) append(Lfz1.KIND_FRAME, keyFrame, isKeyFrame = true, ptsMicros = 0)
    }

    /**
     * Un registro al fichero y, si entró entero, a quien escucha. Un fallo al escribir lo para todo y se dice; un
     * payload que `LFZ1` no admite (más de 8 MiB) es un fallo del códec, porque ningún fotograma real llega a eso.
     */
    private fun append(
        kind: Int,
        payload: ByteArray,
        isKeyFrame: Boolean,
        ptsMicros: Long,
    ) {
        val out = writer
        val flags = if (isKeyFrame) Lfz1.FLAG_KEY_FRAME else 0
        val record = runCatching { Lfz1.encodeRecord(kind, flags, ptsMicros, payload) }.getOrNull()
        val failure = when {
            out == null || record == null -> CaptureFailure.Camera.also {
                log("un registro de ${payload.size} bytes no cabe en LFZ1: el códec no da fotogramas así")
            }
            else -> try {
                out.write(record, isRecord = true)
                null
            } catch (e: IOException) {
                log("no se pudo escribir la grabación: ${e.javaClass.simpleName}")
                CaptureFailure.Storage
            }
        }
        if (failure != null) {
            state = State.FAILED
            report(failure)
        } else if (record != null) {
            if (kind == Lfz1.KIND_FRAME) lastFramePtsMicros = ptsMicros
            runCatching { listener?.onRecord(record, isKeyFrame, ptsMicros) }
                .onFailure { log("quien escucha la grabación lanzó ${it.javaClass.simpleName}; el fichero sigue") }
        }
    }

    private enum class State {
        /** Preparada: el códec codifica y no se escribe nada. */
        IDLE,

        /** Con la cabecera escrita, esperando el fotograma clave que será PTS₀. */
        ARMED,

        /** Escribiendo cada registro. */
        WRITING,

        /** Un fallo paró la escritura; lo que llegue se tira hasta que se pare. */
        FAILED,

        /** Parada, o soltada sin grabar. */
        FINISHED,
    }
}
