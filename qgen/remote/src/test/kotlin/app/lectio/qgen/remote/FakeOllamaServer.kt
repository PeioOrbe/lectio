package app.lectio.qgen.remote

import app.lectio.core.model.RemoteEndpoint
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * Un servidor HTTP de mentira sobre `java.net.ServerSocket`, en 127.0.0.1 y en un puerto libre, para las
 * pruebas que tienen que pasar por la capa HTTP de verdad (D27 del contrato de la fase 9).
 *
 * Ni `com.sun.net.httpserver` —no está en `android.jar`, contra el que se compilan los tests unitarios de
 * un módulo de Android— ni MockWebServer, que sería una biblioteca nueva.
 *
 * Cada conexión se atiende en su hilo: lee la línea de petición y las cabeceras hasta la línea vacía, y
 * `Content-Length` octetos de cuerpo; guarda (método, ruta, cabeceras, cuerpo) y contesta con la siguiente
 * respuesta programada y `Connection: close`.
 *
 * **Una respuesta se retrasa con un cerrojo, nunca durmiendo** (regla 4, y además un test que duerme es un
 * test lento o intermitente): [enqueue] con `hold` la deja esperando a que alguien baje el cerrojo, y
 * mientras espera, otro hilo lee la conexión para notar si el cliente la cierra ([clientClosed]).
 */
internal class FakeOllamaServer : AutoCloseable {

    /** Una petición tal como llegó. Las cabeceras, con el nombre en minúsculas. */
    data class Recorded(
        val method: String,
        val path: String,
        val headers: Map<String, String>,
        val body: String,
    )

    private class Scripted(
        val status: Int,
        val body: String,
        val headers: Map<String, String>,
        val hold: CountDownLatch?,
    )

    private val socket = ServerSocket(0, BACKLOG, InetAddress.getByName(LOOPBACK))
    private val scripted = LinkedBlockingQueue<Scripted>()
    private val recorded = CopyOnWriteArrayList<Recorded>()
    private val arrivals = Semaphore(0)
    private val holds = CopyOnWriteArrayList<CountDownLatch>()

    /** Baja cuando un cliente cierra una conexión cuya respuesta estaba retenida. */
    val clientClosed = CountDownLatch(1)

    init {
        thread(isDaemon = true, name = "fake-ollama-accept") { acceptLoop() }
    }

    val port: Int get() = socket.localPort

    val endpoint: RemoteEndpoint get() = RemoteEndpoint(RemoteEndpoint.HTTP, LOOPBACK, port)

    val baseUrl: String get() = endpoint.baseUrl

    val requests: List<Recorded> get() = recorded.toList()

    /** Programa la siguiente respuesta. Con [hold], no se envía hasta que el cerrojo baja. */
    fun enqueue(
        status: Int,
        body: String = "",
        headers: Map<String, String> = emptyMap(),
        hold: CountDownLatch? = null,
    ) {
        hold?.let { holds += it }
        scripted += Scripted(status, body, headers, hold)
    }

    /** Espera a que llegue una petición más, sin dormir: un semáforo. */
    fun awaitRequest(seconds: Long = WAIT_SECONDS): Boolean = arrivals.tryAcquire(seconds, TimeUnit.SECONDS)

    override fun close() {
        holds.forEach { it.countDown() }
        socket.close()
    }

    private fun acceptLoop() {
        while (!socket.isClosed) {
            val client = try {
                socket.accept()
            } catch (ignored: SocketException) {
                null
            }
            if (client != null) thread(isDaemon = true, name = "fake-ollama-conn") { serve(client) }
        }
    }

    private fun serve(client: Socket) {
        client.use {
            val input = DataInputStream(client.getInputStream())
            val request = try {
                readRequest(input)
            } catch (ignored: IOException) {
                null
            }
            if (request != null) respond(client, input, request)
        }
    }

    private fun respond(
        client: Socket,
        input: InputStream,
        request: Recorded,
    ) {
        recorded += request
        arrivals.release()
        val reply = scripted.poll() ?: UNSCRIPTED
        reply.hold?.let { hold ->
            watchForClose(client, input)
            hold.await(WAIT_SECONDS * 2, TimeUnit.SECONDS)
        }
        if (!client.isClosed) write(client, reply)
    }

    /** Lee la conexión mientras la respuesta está retenida: `-1`, o un error, es que el cliente la cerró. */
    private fun watchForClose(
        client: Socket,
        input: InputStream,
    ) {
        thread(isDaemon = true, name = "fake-ollama-watch") {
            val closed = try {
                input.read() < 0
            } catch (ignored: IOException) {
                !client.isClosed
            }
            if (closed) clientClosed.countDown()
        }
    }

    private fun readRequest(input: DataInputStream): Recorded? {
        val head = readHead(input) ?: return null
        val lines = head.split("\r\n")
        val requestLine = lines.first().split(' ')
        val headers = lines.drop(1).filter { ':' in it }.associate { line ->
            line.substringBefore(':').trim().lowercase() to line.substringAfter(':').trim()
        }
        val length = headers["content-length"]?.toIntOrNull() ?: 0
        val body = ByteArray(length).also { input.readFully(it) }
        return Recorded(requestLine[0], requestLine.getOrElse(1) { "" }, headers, body.decodeToString())
    }

    /** Hasta la línea vacía que cierra las cabeceras, sin ella; null si la conexión se cierra antes. */
    private fun readHead(input: InputStream): String? {
        val bytes = ByteArrayOutputStream()
        var tail = 0
        var next = input.read()
        while (next >= 0 && tail != HEAD_END) {
            bytes.write(next)
            tail = (tail shl BITS_PER_BYTE) or next
            if (tail != HEAD_END) next = input.read()
        }
        return if (tail == HEAD_END) bytes.toString(Charsets.ISO_8859_1.name()).removeSuffix("\r\n\r\n") else null
    }

    private fun write(
        client: Socket,
        reply: Scripted,
    ) {
        val body = reply.body.encodeToByteArray()
        val head = buildString {
            append("HTTP/1.1 ${reply.status} ${reasonOf(reply.status)}\r\n")
            append("Content-Type: application/json; charset=utf-8\r\n")
            append("Content-Length: ${body.size}\r\n")
            append("Connection: close\r\n")
            reply.headers.forEach { (name, value) -> append("$name: $value\r\n") }
            append("\r\n")
        }
        try {
            client.getOutputStream().apply {
                write(head.toByteArray(Charsets.ISO_8859_1))
                write(body)
                flush()
            }
        } catch (ignored: IOException) {
            // El cliente ya se fue: es justo lo que prueba la cancelación.
        }
    }

    private fun reasonOf(status: Int): String = when (status) {
        200 -> "OK"
        302 -> "Found"
        400 -> "Bad Request"
        404 -> "Not Found"
        500 -> "Internal Server Error"
        else -> "Status"
    }

    private companion object {
        const val LOOPBACK = "127.0.0.1"
        const val BACKLOG = 50
        const val WAIT_SECONDS = 5L
        const val HTTP_UNSCRIPTED = 599

        /** Lo que contesta si la prueba no programó nada: un estado que ninguna prueba espera. */
        val UNSCRIPTED = Scripted(HTTP_UNSCRIPTED, """{"error":"sin respuesta programada"}""", emptyMap(), null)

        /** `\r\n\r\n` como los cuatro últimos octetos leídos. */
        const val HEAD_END = 0x0D0A0D0A
        const val BITS_PER_BYTE = 8
    }
}

/**
 * Un doble de [OllamaTransport] para casi todas las pruebas: no abre nada, apunta cada llamada y contesta
 * lo que diga [respond], que también puede lanzar un [TransportFailure].
 */
internal class ScriptedTransport(
    private val respond: (Call) -> HttpReply,
) : OllamaTransport {

    data class Call(
        val method: String,
        val endpoint: RemoteEndpoint,
        val path: String,
        val body: String?,
        val readTimeoutMillis: Int,
    ) {
        /** El cuerpo de un `POST /api/chat`, leído. */
        val chat: ChatRequest by lazy { ollamaJson.decodeFromString(ChatRequest.serializer(), requireNotNull(body)) }

        /** Qué llamada es, por su esquema. */
        val kind: Kind
            get() = when (chat.format) {
                Prompts.CHUNK_SCHEMA -> Kind.CHUNK
                Prompts.DIGEST_SCHEMA -> Kind.DIGEST
                Prompts.CONDENSE_SCHEMA -> Kind.CONDENSE
                Prompts.VERIFY_SCHEMA -> Kind.VERIFY
                else -> error("esquema desconocido")
            }

        /** El mensaje del usuario. */
        val user: String get() = chat.messages.last().content

        /** El del sistema. */
        val system: String get() = chat.messages.first().content
    }

    enum class Kind { CHUNK, DIGEST, CONDENSE, VERIFY }

    val calls = CopyOnWriteArrayList<Call>()

    fun callsOf(kind: Kind): List<Call> = calls.filter { it.method == "POST" && it.kind == kind }

    override suspend fun get(
        endpoint: RemoteEndpoint,
        path: String,
        readTimeoutMillis: Int,
    ): HttpReply = answer(Call("GET", endpoint, path, null, readTimeoutMillis))

    override suspend fun post(
        endpoint: RemoteEndpoint,
        path: String,
        jsonBody: String,
        readTimeoutMillis: Int,
    ): HttpReply = answer(Call("POST", endpoint, path, jsonBody, readTimeoutMillis))

    private fun answer(call: Call): HttpReply {
        calls += call
        return respond(call)
    }
}

/**
 * La respuesta de `/api/chat` con [content] como mensaje: lo que Ollama devuelve con `stream = false`.
 */
internal fun chatReply(
    content: String,
    model: String = "qwen3.5:9b",
    promptEvalCount: Int = 1200,
    doneReason: String = "stop",
    status: Int = 200,
): HttpReply {
    val json: JsonObject = buildJsonObject {
        put("model", model)
        putJsonObject("message") {
            put("role", "assistant")
            put("content", content)
        }
        put("done", true)
        put("done_reason", doneReason)
        put("prompt_eval_count", promptEvalCount)
        put("eval_count", 500)
    }
    return HttpReply(status, json.toString())
}

/**
 * La respuesta de una verificación que elige la opción cuyo texto es [chosen], leyendo en el prompt en qué
 * posición la dejó el barajado. Si no está, contesta `-1`.
 */
internal fun verifyReplyChoosing(
    call: ScriptedTransport.Call,
    chosen: String,
): HttpReply {
    val position = Regex("""^(\d): (.*)$""", RegexOption.MULTILINE).findAll(call.user)
        .firstOrNull { it.groupValues[2] == chosen }
        ?.groupValues
        ?.get(1)
        ?.toInt()
        ?: -1
    return chatReply("""{"respuesta": $position}""")
}
