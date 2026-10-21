package app.lectio.data.strength.remote

import app.lectio.core.model.RemoteEndpoint
import app.lectio.domain.strength.ClipDownload
import app.lectio.domain.strength.ClipRequest
import app.lectio.domain.strength.ClipsResult
import app.lectio.domain.strength.CompleteResult
import app.lectio.domain.strength.FilePassResult
import app.lectio.domain.strength.LiveChannel
import app.lectio.domain.strength.PcHello
import app.lectio.domain.strength.PcPairing
import app.lectio.domain.strength.StrengthPcLink
import app.lectio.domain.strength.UploadResult
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * El enlace de la tableta con el servicio de la fuerza del PC (fase 12, contrato de la capa B, §3 y §4; G742 y G745),
 * sobre OkHttp: `hello`, el directo por WebSocket ([OkHttpLiveChannel]), la subida de la grabación entera y, desde la
 * capa E (G769), los clips de cada serie y el borrado de la grabación en el PC, y desde la capa C, lo que el PC vio al
 * analizar la grabación subida entera ([analysis]), tal como los define
 * `pc/fuerza/protocol.md`. Es `@Singleton` (`StrengthRemoteModule`) y tiene **un solo cliente**,
 * [strengthHttpClient], sin proxy, sin redirecciones y sin comprimir; [completeClient], [uploadClient] y [clipsClient]
 * son ese mismo, con sus conexiones y sus hilos, y otro plazo o sin reintentos.
 *
 * **La regla 7 antes de cada petición y de cada conexión** ([lanUrl]): con una dirección que no es `http` de la red
 * local no se abre nada —`hello` da [PcHello.NotLocal], el directo nace [app.lectio.domain.strength.LiveState.Failed]
 * y las demás fallan—. Los casos de uso ya lo miran antes; aquí se vuelve a mirar porque el texto en claro vale para
 * toda la app y esta es la última puerta antes de la red.
 *
 * **Nunca lanza por la red**: un PC que no contesta es [PcHello.Unreachable], null o un `Failed` con un código fijo
 * ([reasonOf]); y cancelar a quien espera cancela la petición. Lo que contesta el PC se traduce en [helloOf],
 * [uploadResultOf], [completeResultOf], [clipsResultOf] y [recordingDeletedOf], y lo que no es del protocolo nunca
 * cuenta como un éxito.
 *
 * **Un clip se descarga en flujo a un fichero nuevo de [clipsDirectory]**, la caché de la tableta, comprobado contra
 * su SHA-256 mientras se escribe y con un tope de [maxClipBytes] ([download]): nunca entero en memoria, y nunca por
 * `exchange`, que lee como mucho [MAX_REPLY_BYTES]. El fichero es de quien lo pide, que lo borra al acabar; el primero
 * que se guarda en cada proceso borra antes los que dejó uno anterior que murió con un clip abierto ([leftovers]).
 *
 * **Lo que no hace**: decidir nada —si se graba con directo, qué es un hueco, cuándo se reintenta, cuánto mide un
 * trozo o qué clips se piden y cuándo se borra es de `:domain`—, leer la grabación del disco, ni registrar nada: ni
 * cuerpos ni el token. Tampoco resuelve los nombres para comprobarlos: `localhost` y los `.local` son locales por su
 * forma ([RemoteEndpoint.isLocalHost]), y el riesgo de un `.local` que alguien de la red conteste con una IP de fuera
 * es el que ya acepta esa política.
 */
internal class OkHttpStrengthPcLink(
    /** Donde se descargan los clips: una carpeta de la caché de la tableta (`StrengthRemoteModule`). */
    private val clipsDirectory: File,
    /** El tope de un clip ([MAX_CLIP_BYTES]); las pruebas le ponen uno pequeño. */
    private val maxClipBytes: Long = MAX_CLIP_BYTES,
) : StrengthPcLink {
    /** El cliente de todo el enlace ([strengthHttpClient]). */
    internal val client: OkHttpClient = strengthHttpClient()

    /** Si quedan por borrar los clips de un proceso anterior: hasta que se guarda el primero de este ([ClipTarget]). */
    private val leftovers = AtomicBoolean(true)

    /**
     * El mismo cliente —su reserva de conexiones y sus hilos— con 300 s para leer: `complete` espera a que el PC lea la
     * grabación entera para calcular su SHA-256 (`protocol.md` §2.3).
     */
    internal val completeClient: OkHttpClient = client.newBuilder()
        .readTimeout(COMPLETE_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    /**
     * El mismo cliente **sin los reintentos de OkHttp**, para el `PUT`. OkHttp repite solo, sin decírselo a nadie, una
     * petición que recibe un `408`, y también alguna cortada: aquí sería volver a mandar un trozo de hasta 64 MiB para
     * recibir el `409` con lo que ya tiene el PC (`protocol.md` §2.3). Quien decide repetir es la subida
     * (`UploadPendingRecording`), que empieza siempre preguntando con [uploadedBytes]; el `408` le llega tal cual.
     */
    internal val uploadClient: OkHttpClient = client.newBuilder()
        .retryOnConnectionFailure(false)
        .build()

    /**
     * El mismo cliente con 300 s para leer y **sin los reintentos de OkHttp**, para `POST …/clips` (capa E, G769):
     * el PC lee la grabación entera y escribe un MP4 por serie antes de contestar (`protocol.md` §2.4). Un reintento
     * callado de OkHttp volvería a esperar el cerrojo de la sesión en el PC detrás del corte que ya estaba en marcha;
     * quien decide repetir es `TidyDefinitiveSessions`, en su próxima pasada.
     */
    internal val clipsClient: OkHttpClient = client.newBuilder()
        .readTimeout(CLIPS_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()

    /** `GET /v1/hello` (`protocol.md` §2.2), con el token solo si lo hay: sin él, solo dice si es Lectio. */
    override suspend fun hello(
        endpoint: RemoteEndpoint,
        token: String?,
    ): PcHello {
        val url = endpoint.lanUrl(HELLO_PATH) ?: return PcHello.NotLocal
        return try {
            helloOf(client.exchange(requestTo(url, token).build()))
        } catch (ignored: IOException) {
            PcHello.Unreachable
        }
    }

    /**
     * `GET /v1/sessions/{id}/live` como WebSocket (`protocol.md` §3), con la autorización. OkHttp lo abre con la URL
     * `http://`: por el cable es el mismo `GET` con `Upgrade: websocket` que el de una `ws://`. Vuelve en el acto, sin
     * esperar a que se abra; lo que pasa después lo dice el estado del canal.
     */
    override fun openLive(
        pairing: PcPairing,
        sessionId: String,
    ): LiveChannel {
        val url = pairing.endpoint.lanUrl(sessionPath(sessionId, LIVE)) ?: return RefusedLiveChannel(NOT_LOCAL)
        val request = requestTo(url, pairing.token).build()
        return OkHttpLiveChannel { events -> client.newWebSocket(request, events) }
    }

    /** `GET /v1/sessions/{id}/upload` (`protocol.md` §2.3): cuántos bytes tiene el PC; null si no lo dice. */
    override suspend fun uploadedBytes(
        pairing: PcPairing,
        sessionId: String,
    ): Long? {
        val url = pairing.endpoint.lanUrl(sessionPath(sessionId, UPLOAD)) ?: return null
        return try {
            uploadedBytesOf(client.exchange(requestTo(url, pairing.token).build()))
        } catch (ignored: IOException) {
            null
        }
    }

    /**
     * `PUT /v1/sessions/{id}/upload?offset=N` (`protocol.md` §2.3) con [bytes] tal cual, como
     * `application/octet-stream`, una sola vez ([uploadClient]). Un corte a mitad no pierde lo que llegó, que el PC
     * guarda según le llega: lo dirá el siguiente [uploadedBytes].
     */
    override suspend fun upload(
        pairing: PcPairing,
        sessionId: String,
        offset: Long,
        bytes: ByteArray,
    ): UploadResult {
        val url = pairing.endpoint.lanUrl(sessionPath(sessionId, UPLOAD), OFFSET to offset.toString())
            ?: return UploadResult.Failed(NOT_LOCAL)
        val request = requestTo(url, pairing.token).put(bytes.toRequestBody(OCTET_STREAM)).build()
        return try {
            uploadResultOf(uploadClient.exchange(request))
        } catch (e: IOException) {
            UploadResult.Failed(reasonOf(e))
        }
    }

    /** `POST /v1/sessions/{id}/upload/complete` (`protocol.md` §2.3), esperando hasta 300 s ([completeClient]). */
    override suspend fun complete(
        pairing: PcPairing,
        sessionId: String,
        bytes: Long,
        sha256: String,
    ): CompleteResult {
        val url = pairing.endpoint.lanUrl(sessionPath(sessionId, UPLOAD, COMPLETE))
            ?: return CompleteResult.Failed(NOT_LOCAL)
        val request = requestTo(url, pairing.token).post(completeBody(bytes, sha256).toRequestBody(JSON)).build()
        return try {
            completeResultOf(completeClient.exchange(request))
        } catch (e: IOException) {
            CompleteResult.Failed(reasonOf(e))
        }
    }

    /**
     * `POST /v1/sessions/{id}/clips` (`protocol.md` §2.4) con [requests] en su orden, esperando hasta 300 s y una sola
     * vez ([clipsClient]). Un PC que no contesta a tiempo es `Failed` con su código, y los clips que llegara a cortar
     * se quedan en el PC: la próxima vez los da sin volver a cortarlos, porque el corte es idempotente.
     */
    override suspend fun cutClips(
        pairing: PcPairing,
        sessionId: String,
        requests: List<ClipRequest>,
    ): ClipsResult {
        val url = pairing.endpoint.lanUrl(sessionPath(sessionId, CLIPS)) ?: return ClipsResult.Failed(NOT_LOCAL)
        val request = requestTo(url, pairing.token).post(clipsBody(requests).toRequestBody(JSON)).build()
        return try {
            clipsResultOf(clipsClient.exchange(request), requests)
        } catch (e: IOException) {
            ClipsResult.Failed(reasonOf(e))
        }
    }

    /**
     * `GET /v1/sessions/{id}/clips/{name}` (`protocol.md` §2.4), en flujo a un fichero nuevo de [clipsDirectory]
     * ([download]). Una dirección que no es `http` de la red local no abre nada, y para quien lo enseña es que el PC no
     * responde: el puerto no tiene una respuesta para eso, y ninguna otra sería verdad.
     */
    override suspend fun downloadClip(
        pairing: PcPairing,
        sessionId: String,
        name: String,
        sha256: String,
    ): ClipDownload {
        val url = pairing.endpoint.lanUrl(sessionPath(sessionId, CLIPS, name)) ?: return ClipDownload.Unreachable
        val target = ClipTarget(clipsDirectory, sha256, maxClipBytes, leftovers)
        return client.download(requestTo(url, pairing.token).build(), target)
    }

    /** `DELETE /v1/sessions/{id}/recording` (`protocol.md` §2.4): true solo con su `200 {"deleted": n}`. */
    override suspend fun deleteRecording(
        pairing: PcPairing,
        sessionId: String,
    ): Boolean {
        val url = pairing.endpoint.lanUrl(sessionPath(sessionId, RECORDING)) ?: return false
        return try {
            recordingDeletedOf(client.exchange(requestTo(url, pairing.token).delete().build()))
        } catch (ignored: IOException) {
            false
        }
    }

    /**
     * `GET /v1/sessions/{id}/analysis` (`protocol.md` §2.5; capa C, contrato de la capa C1 §3.2), con su propio tope de
     * respuesta, [MAX_ANALYSIS_BYTES], porque trae los eventos de la sesión entera; lo demás lee [MAX_REPLY_BYTES]. Los
     * eventos se leen con el traductor del directo ([analysisResultOf]). Una dirección que no es `http` de la red local
     * no abre nada, y para quien pregunta es que el PC no responde, como en [downloadClip].
     */
    override suspend fun analysis(
        pairing: PcPairing,
        sessionId: String,
    ): FilePassResult {
        val url = pairing.endpoint.lanUrl(sessionPath(sessionId, ANALYSIS)) ?: return FilePassResult.Unreachable
        return try {
            analysisResultOf(client.exchange(requestTo(url, pairing.token).build(), MAX_ANALYSIS_BYTES))
        } catch (ignored: IOException) {
            FilePassResult.Unreachable
        }
    }
}

private const val LIVE = "live"
private const val UPLOAD = "upload"
private const val COMPLETE = "complete"
private const val OFFSET = "offset"
private const val CLIPS = "clips"
private const val RECORDING = "recording"
private const val ANALYSIS = "analysis"

private val HELLO_PATH = listOf("v1", "hello")
private val OCTET_STREAM = "application/octet-stream".toMediaType()
private val JSON = "application/json; charset=utf-8".toMediaType()

/** `v1/sessions/{id}/…`, con el id como un segmento. */
private fun sessionPath(
    sessionId: String,
    vararg rest: String,
): List<String> = listOf("v1", "sessions", sessionId) + rest
