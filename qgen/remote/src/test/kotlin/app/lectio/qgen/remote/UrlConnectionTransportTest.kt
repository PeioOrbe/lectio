package app.lectio.qgen.remote

import app.lectio.core.model.RemoteEndpoint
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.Proxy
import java.net.ProxySelector
import java.net.ServerSocket
import java.net.SocketAddress
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL
import java.net.UnknownHostException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible

/**
 * La capa HTTP de verdad, contra el servidor de mentira de [FakeOllamaServer] (docs/10 §146, regla 7): la
 * política de red antes de abrir nada, http sin el proxy del sistema, las redirecciones que no se siguen,
 * la cancelación que cierra la conexión en curso (regla 4) y si un fallo llegó a pasar por el PC o no (R1
 * de la revisión de la fase 9), que es lo que decide si la cola sigue con otros textos.
 */
class UrlConnectionTransportTest : StringSpec({

    "un POST de ida y vuelta, con su Content-Length y en UTF-8" {
        FakeOllamaServer().use { server ->
            server.enqueue(200, """{"respuesta": "sí, «claro»"}""")
            val body = """{"texto": "El niño dijo «¿qué?» —y se fue."}"""

            val reply = UrlConnectionTransport().post(server.endpoint, "/api/chat", body, readTimeoutMillis = 5_000)

            reply shouldBe HttpReply(200, """{"respuesta": "sí, «claro»"}""")
            val request = server.requests.single()
            request.method shouldBe "POST"
            request.path shouldBe "/api/chat"
            request.body shouldBe body
            withClue("la longitud en octetos, no en caracteres: las tildes y las comillas ocupan dos") {
                request.headers["content-length"] shouldBe body.encodeToByteArray().size.toString()
            }
            request.headers["content-type"].orEmpty() shouldStartWith "application/json"
        }
    }

    "un GET sin cuerpo, y un estado de error vuelve con su cuerpo, sin lanzar" {
        FakeOllamaServer().use { server ->
            server.enqueue(404, """{"error":"model not found"}""")

            val reply = UrlConnectionTransport().get(server.endpoint, "/api/tags", readTimeoutMillis = 5_000)

            reply shouldBe HttpReply(404, """{"error":"model not found"}""")
            server.requests.single().method shouldBe "GET"
        }
    }

    "un puerto cerrado es Unreachable" {
        val closedPort = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }

        val failure = shouldThrow<TransportFailure.Unreachable> {
            UrlConnectionTransport().get(RemoteEndpoint("http", "127.0.0.1", closedPort), "/api/version", 1_000)
        }

        withClue("un código, no el mensaje de la excepción") {
            (failure.reason in setOf("CONNECTION_REFUSED", "TIMEOUT")) shouldBe true
        }
        withClue("la conexión no llegó a abrirse: el PC no atendió (R1)") {
            failure.reachedServer shouldBe false
        }
    }

    "un plazo de lectura agotado después de conectar es reachedServer: el PC aceptó la conexión (R1)" {
        FakeOllamaServer().use { server ->
            server.enqueue(200, """{"tarde": true}""", hold = CountDownLatch(1))

            // 300 ms bastan: el servidor no contesta hasta que se cierra, así que el plazo se agota siempre.
            val transport = UrlConnectionTransport()
            val failure = shouldThrow<TransportFailure.Unreachable> {
                transport.post(server.endpoint, "/api/chat", """{"model": "m"}""", readTimeoutMillis = 300)
            }

            failure.reason shouldBe "TIMEOUT"
            failure.reachedServer shouldBe true
            runInterruptible(Dispatchers.IO) { server.awaitRequest() } shouldBe true
        }
    }

    "un fallo al conectar no es reachedServer, sea el plazo, el host o la ruta (R1)" {
        val failures = listOf(
            SocketTimeoutException("connect timed out"),
            UnknownHostException("pc.casa"),
            NoRouteToHostException("no route"),
            ConnectException("refused"),
        ).map { cause ->
            shouldThrow<TransportFailure.Unreachable> {
                UrlConnectionTransport(open = { url -> ScriptedConnection(url, atConnect = cause) })
                    .get(LAN, "/api/version", readTimeoutMillis = 1_000)
            }
        }

        failures.map { it.reason } shouldBe listOf("TIMEOUT", "UNKNOWN_HOST", "NO_ROUTE_TO_HOST", "CONNECTION_REFUSED")
        failures.map { it.reachedServer } shouldBe listOf(false, false, false, false)
    }

    "después de conectar, un plazo o un corte son reachedServer; un rechazo al reabrir, no (R1)" {
        suspend fun failureAtResponse(cause: IOException): TransportFailure.Unreachable =
            shouldThrow<TransportFailure.Unreachable> {
                UrlConnectionTransport(open = { url -> ScriptedConnection(url, atResponse = cause) })
                    .post(LAN, "/api/chat", "{}", readTimeoutMillis = 1_000)
            }

        failureAtResponse(SocketTimeoutException("Read timed out")).reachedServer shouldBe true
        failureAtResponse(SocketException("Connection reset")).reachedServer shouldBe true
        withClue("una conexión reutilizada que hay que reabrir y ya no abre: el PC no está") {
            failureAtResponse(ConnectException("refused")).reachedServer shouldBe false
        }
    }

    "http no pasa por el proxy del sistema: el socket va al host comprobado (R5, hallazgo 16)" {
        FakeOllamaServer().use { proxy ->
            FakeOllamaServer().use { server ->
                proxy.enqueue(200, """{"via": "proxy"}""")
                server.enqueue(200, """{"via": "directo"}""")
                val previous = ProxySelector.getDefault()
                ProxySelector.setDefault(everythingThrough(proxy.port))
                val reply = try {
                    UrlConnectionTransport().post(server.endpoint, "/api/chat", "{}", readTimeoutMillis = 5_000)
                } finally {
                    ProxySelector.setDefault(previous)
                }

                reply.body shouldBe """{"via": "directo"}"""
                proxy.requests.shouldBeEmpty()
                server.requests.single().path shouldBe "/api/chat"
            }
        }
    }

    "https sí deja el proxy del sistema: lo que viaja va cifrado (R5)" {
        proxyFor(URL("https://ollama.ejemplo.com/api/chat")) shouldBe null
        proxyFor(URL("http://192.168.1.20:11434/api/chat")) shouldBe Proxy.NO_PROXY
    }

    "http a una IP pública es NotAllowed sin abrir ningún socket" {
        val opened = mutableListOf<URL>()
        val transport = UrlConnectionTransport(
            open = { url ->
                opened += url
                error("no debería abrirse")
            },
        )

        val failure = shouldThrow<TransportFailure.NotAllowed> {
            transport.post(RemoteEndpoint("http", "203.0.113.5", 11_434), "/api/chat", "{}", 1_000)
        }

        failure.host shouldBe "203.0.113.5"
        opened.shouldBeEmpty()
        withClue("con https, el mismo host sí se intentaría: la regla es solo para el texto en claro") {
            RemoteEndpoint("https", "203.0.113.5", 443).isAllowed shouldBe true
        }
    }

    "un 302 no se sigue" {
        FakeOllamaServer().use { server ->
            server.enqueue(302, "", headers = mapOf("Location" to "${server.baseUrl}/otra"))
            server.enqueue(200, """{"no": "debería pedirse"}""")

            val reply = UrlConnectionTransport().get(server.endpoint, "/api/version", readTimeoutMillis = 5_000)

            reply.status shouldBe 302
            server.requests shouldHaveSize 1
        }
    }

    "cancelar durante una respuesta lenta vuelve en menos de 2 s y el servidor ve la conexión cerrada" {
        FakeOllamaServer().use { server ->
            val hold = CountDownLatch(1)
            server.enqueue(200, """{"tarde": true}""", hold = hold)
            val transport = UrlConnectionTransport()

            coroutineScope {
                val call = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
                    transport.post(server.endpoint, "/api/chat", """{"model": "m"}""", readTimeoutMillis = 30_000)
                }
                runInterruptible(Dispatchers.IO) { server.awaitRequest() } shouldBe true

                val started = TimeSource.Monotonic.markNow()
                call.cancelAndJoin()
                val elapsed = started.elapsedNow()

                withClue("tardó $elapsed") { (elapsed < 2.seconds) shouldBe true }
                call.isCancelled shouldBe true
            }
            withClue("disconnect() cerró el socket: el servidor lo nota sin que la respuesta llegue a salir") {
                runInterruptible(Dispatchers.IO) { server.clientClosed.await(2, TimeUnit.SECONDS) } shouldBe true
            }
            hold.countDown()
        }
    }
})

/** Una dirección de la red local, que la política admite en claro. */
private val LAN = RemoteEndpoint(RemoteEndpoint.HTTP, "192.168.1.20", 11_434)

/**
 * Una conexión que no abre ningún socket y falla donde se le diga: al conectar ([atConnect]) o al leer el
 * estado, ya conectada ([atResponse]). Así se prueba en qué lado de `connect()` cae cada fallo sin depender
 * de la red de la máquina que corre el test.
 */
private class ScriptedConnection(
    url: URL,
    private val atConnect: IOException? = null,
    private val atResponse: IOException? = null,
) : HttpURLConnection(url) {

    override fun connect() {
        if (atConnect != null) throw atConnect
    }

    override fun disconnect() = Unit

    override fun usingProxy(): Boolean = false

    override fun getOutputStream(): OutputStream = ByteArrayOutputStream()

    override fun getResponseCode(): Int {
        if (atResponse != null) throw atResponse
        return HttpURLConnection.HTTP_OK
    }

    override fun getInputStream(): InputStream = ByteArrayInputStream("{}".encodeToByteArray())
}

/** Un selector de proxy que manda todo, también la red local, al proxy de mentira de [port]. */
private fun everythingThrough(port: Int): ProxySelector = object : ProxySelector() {
    override fun select(uri: URI?): List<Proxy> =
        listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress(InetAddress.getByName("127.0.0.1"), port)))

    override fun connectFailed(
        uri: URI?,
        address: SocketAddress?,
        e: IOException?,
    ) = Unit
}
