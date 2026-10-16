package app.lectio.qgen.remote

import app.lectio.qgen.api.ConnectionProbe
import app.lectio.qgen.api.RemoteModelTarget
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.net.InetAddress
import java.net.ServerSocket

/**
 * «Probar conexión» (docs/10 §146, D25 del contrato de la fase 9): `GET /api/version` y `GET /api/tags`
 * por la capa HTTP de verdad, contra el servidor de mentira. No envía texto, así que no pasa por el aviso
 * de §147b; sí por la política de red.
 */
class ProbeTest : StringSpec({

    "Ready con la versión y el modelo presente" {
        FakeOllamaServer().use { server ->
            server.enqueue(200, """{"version":"0.12.3"}""")
            server.enqueue(200, TAGS)

            val probe = OllamaBookQuestionModel().probe(RemoteModelTarget(server.baseUrl, "qwen3.5:9b"))

            probe shouldBe ConnectionProbe.Ready("0.12.3", "qwen3.5:9b")
            server.requests.map { it.method to it.path } shouldBe
                listOf("GET" to "/api/version", "GET" to "/api/tags")
            withClue("no envía texto: ninguna de las dos lleva cuerpo") {
                server.requests.map { it.body }.filter { it.isNotEmpty() }.shouldBeEmpty()
            }
        }
    }

    "un modelo sin etiqueta encuentra su «:latest»" {
        FakeOllamaServer().use { server ->
            server.enqueue(200, """{"version":"0.12.3"}""")
            server.enqueue(200, TAGS)

            val probe = OllamaBookQuestionModel().probe(RemoteModelTarget(server.baseUrl, "gemma4"))

            probe shouldBe ConnectionProbe.Ready("0.12.3", "gemma4:latest")
        }
    }

    "ModelMissing lista los modelos que sí tiene" {
        FakeOllamaServer().use { server ->
            server.enqueue(200, """{"version":"0.12.3"}""")
            server.enqueue(200, TAGS)

            val probe = OllamaBookQuestionModel().probe(RemoteModelTarget(server.baseUrl, "llama3.1:8b"))

            probe shouldBe ConnectionProbe.ModelMissing(
                serverVersion = "0.12.3",
                model = "llama3.1:8b",
                available = listOf("qwen3.5:9b", "gemma4:latest"),
            )
            withClue("con etiqueta no se prueba «:latest»: «qwen3.5» no es «qwen3.5:9b»") {
                server.enqueue(200, """{"version":"0.12.3"}""")
                server.enqueue(200, TAGS)
                OllamaBookQuestionModel().probe(RemoteModelTarget(server.baseUrl, "qwen3.5:4b"))
                    .shouldBeInstanceOf<ConnectionProbe.ModelMissing>()
            }
        }
    }

    "una respuesta que no es JSON, o que no trae «version», no es un Ollama" {
        FakeOllamaServer().use { server ->
            server.enqueue(200, "<html><body>Router</body></html>")
            OllamaBookQuestionModel().probe(RemoteModelTarget(server.baseUrl, "qwen3.5:9b"))
                .shouldBeInstanceOf<ConnectionProbe.NotOllama>()

            server.enqueue(200, """{"nombre":"otra cosa"}""")
            OllamaBookQuestionModel().probe(RemoteModelTarget(server.baseUrl, "qwen3.5:9b"))
                .shouldBeInstanceOf<ConnectionProbe.NotOllama>()

            server.enqueue(404, "Not Found")
            OllamaBookQuestionModel().probe(RemoteModelTarget(server.baseUrl, "qwen3.5:9b")) shouldBe
                ConnectionProbe.NotOllama("HTTP 404")
        }
    }

    "sin servidor es Unreachable; http a una IP pública, NotAllowed; y lo que no se entiende, InvalidAddress" {
        val closedPort = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val model = OllamaBookQuestionModel()

        model.probe(RemoteModelTarget("http://127.0.0.1:$closedPort", "qwen3.5:9b"))
            .shouldBeInstanceOf<ConnectionProbe.Unreachable>()
        model.probe(RemoteModelTarget("http://203.0.113.5:11434", "qwen3.5:9b")) shouldBe
            ConnectionProbe.NotAllowed("203.0.113.5")
        model.probe(RemoteModelTarget("http://pc.casa/api", "qwen3.5:9b")) shouldBe ConnectionProbe.InvalidAddress
        model.probe(RemoteModelTarget("", "qwen3.5:9b")) shouldBe ConnectionProbe.InvalidAddress
    }
})

/** Lo que contesta `/api/tags`: cada modelo con su nombre completo, la etiqueta incluida. */
private const val TAGS =
    """{"models":[{"name":"qwen3.5:9b","model":"qwen3.5:9b","size":6600000000},""" +
        """{"name":"gemma4:latest","model":"gemma4:latest","size":9600000000}]}"""
