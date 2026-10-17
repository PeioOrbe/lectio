package app.lectio.data.strength.remote

import app.lectio.core.model.RemoteEndpoint
import app.lectio.domain.strength.LiveChannel
import app.lectio.domain.strength.LiveState
import app.lectio.domain.strength.PcPairing
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

/*
 * El PC de mentira de las pruebas: MockWebServer en 127.0.0.1, que es `http` de la red local para
 * `RemoteEndpoint.isLanHttp`, contesta lo que se le encola y, para el directo, abre un WebSocket de verdad.
 */

/** Lo que se espera a algo que tiene que pasar ya: de sobra en una máquina lenta, sin dejar una prueba colgada. */
internal const val WAIT_MILLIS = 10_000L

internal const val LOOPBACK = "127.0.0.1"

/** Un PC de mentira, arrancado en 127.0.0.1 y cerrado al acabar [block]. */
internal inline fun <T> withPc(block: (MockWebServer) -> T): T = MockWebServer().use { server ->
    server.start(InetAddress.getByName(LOOPBACK), 0)
    block(server)
}

/** La dirección del PC de mentira, como la daría `RemoteEndpoint.parse`. */
internal val MockWebServer.endpoint: RemoteEndpoint
    get() = RemoteEndpoint(RemoteEndpoint.HTTP, LOOPBACK, port)

internal fun MockWebServer.pairing(): PcPairing = PcPairing(endpoint, TOKEN)

/** Una respuesta con [code] y [body] tal cual. */
internal fun reply(
    code: Int,
    body: String,
): MockResponse = MockResponse(code = code, body = body)

/** La siguiente petición que recibió el PC; falla si no llega. */
internal suspend fun MockWebServer.nextRequest(): RecordedRequest =
    runInterruptible(Dispatchers.IO) { takeRequest(WAIT_MILLIS, TimeUnit.MILLISECONDS) }.shouldNotBeNull()

/** Un puerto de 127.0.0.1 en el que no escucha nadie: un PC apagado. */
internal fun closedPort(): Int = ServerSocket(0, 1, InetAddress.getByName(LOOPBACK)).use { it.localPort }

/**
 * La carpeta de los clips de las pruebas que no descargan ninguno: una del temporal del sistema, la misma para todas.
 * Las que descargan usan la suya ([withClipsDirectory]), para ver qué queda dentro.
 */
internal fun testClipsDirectory(): File = sharedClipsDirectory

/** El enlace de verdad, con su carpeta de clips y su tope; de fábrica, los de [testClipsDirectory] y la app. */
internal fun testLink(
    clipsDirectory: File = testClipsDirectory(),
    maxClipBytes: Long = MAX_CLIP_BYTES,
): OkHttpStrengthPcLink = OkHttpStrengthPcLink(clipsDirectory, maxClipBytes)

/** Una carpeta nueva y vacía para los clips que descarga [block], borrada al acabar. */
internal inline fun <T> withClipsDirectory(block: (File) -> T): T {
    val directory = Files.createTempDirectory("lectio-clips-").toFile()
    try {
        return block(directory)
    } finally {
        directory.deleteRecursively()
    }
}

private val sharedClipsDirectory: File by lazy { Files.createTempDirectory("lectio-clips-").toFile() }

/** El primer estado del canal que cumple [predicate]; falla si no llega. */
internal suspend fun LiveChannel.awaitState(predicate: (LiveState) -> Boolean): LiveState =
    withTimeout(WAIT_MILLIS) { state.first(predicate) }

/** Espera a que el canal salga de `Connecting`, y tiene que ser a `Open`. */
internal suspend fun LiveChannel.awaitOpen() {
    awaitState { it != LiveState.Connecting } shouldBe LiveState.Open
}

/**
 * Un directo de prueba: el PC de mentira, con [pc] como su lado del WebSocket, y el enlace de verdad que lo abre. Al
 * acabar, [withLivePc] cancela los canales que se abrieron, para que el PC no se quede esperando a nadie.
 */
internal class LivePc(
    val server: MockWebServer,
    val pc: FakePcSocket,
) {
    val link = testLink()
    private val opened = mutableListOf<LiveChannel>()

    /** El directo de la sesión de `sample.lfz`, que el PC acepta abrir. */
    fun open(): LiveChannel {
        server.enqueue(MockResponse.Builder().webSocketUpgrade(pc).build())
        return link.openLive(server.pairing(), SAMPLE_ID).also { opened += it }
    }

    fun close() = opened.forEach { it.cancel() }
}

/** Un [LivePc] para [block]; [onText] es lo que hace el PC con cada texto que recibe, además de guardarlo. */
internal inline fun withLivePc(
    noinline onText: (WebSocket, String) -> Unit = { _, _ -> },
    block: (LivePc) -> Unit,
) = withPc { server ->
    val live = LivePc(server, FakePcSocket(onText))
    try {
        block(live)
    } finally {
        live.close()
    }
}

/**
 * El lado del PC del WebSocket: guarda en orden lo que recibe —los binarios como `ByteArray`, los textos como
 * `String`— y hace [onText] con cada texto desde el hilo de OkHttp. Contesta el cierre de la tableta, como el PC.
 */
internal class FakePcSocket(private val onText: (WebSocket, String) -> Unit) : WebSocketListener() {
    private val opened = CompletableDeferred<WebSocket>()
    private val tabletClose = CompletableDeferred<Int>()
    private val ended = CompletableDeferred<Unit>()
    private val messages = Channel<Any>(Channel.UNLIMITED)

    /** Su WebSocket, en cuanto se abre: para mandarle cosas a la tableta y cerrarle. */
    suspend fun socket(): WebSocket = withTimeout(WAIT_MILLIS) { opened.await() }

    suspend fun nextBinary(): ByteArray = next().shouldBeInstanceOf<ByteArray>()

    suspend fun nextText(): String = next().shouldBeInstanceOf<String>()

    /** El código con que la tableta contestó o empezó un cierre. */
    suspend fun tabletCloseCode(): Int = withTimeout(WAIT_MILLIS) { tabletClose.await() }

    /** Espera a que la conexión se acabe por el lado del PC: cerrada o rota. */
    suspend fun awaitEnd() = withTimeout(WAIT_MILLIS) { ended.await() }

    /** Lo que llegó y no se ha leído. */
    fun unread(): List<Any> = generateSequence { messages.tryReceive().getOrNull() }.toList()

    private suspend fun next(): Any = withTimeout(WAIT_MILLIS) { messages.receive() }

    override fun onOpen(
        webSocket: WebSocket,
        response: Response,
    ) {
        opened.complete(webSocket)
    }

    override fun onMessage(
        webSocket: WebSocket,
        text: String,
    ) {
        messages.trySend(text)
        onText(webSocket, text)
    }

    override fun onMessage(
        webSocket: WebSocket,
        bytes: ByteString,
    ) {
        messages.trySend(bytes.toByteArray())
    }

    override fun onClosing(
        webSocket: WebSocket,
        code: Int,
        reason: String,
    ) {
        tabletClose.complete(code)
        webSocket.close(NORMAL_CLOSE, null)
    }

    override fun onClosed(
        webSocket: WebSocket,
        code: Int,
        reason: String,
    ) {
        ended.complete(Unit)
    }

    override fun onFailure(
        webSocket: WebSocket,
        t: Throwable,
        response: Response?,
    ) {
        ended.complete(Unit)
    }

    private companion object {
        const val NORMAL_CLOSE = 1000
    }
}
