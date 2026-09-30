package app.lectio.qgen.remote

import app.lectio.core.model.RemoteEndpoint
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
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
 * política de red antes de abrir nada, las redirecciones que no se siguen y la cancelación que cierra la
 * conexión en curso (regla 4).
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
