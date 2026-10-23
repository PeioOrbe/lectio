package app.lectio.data.strength.remote

import app.lectio.core.model.RemoteEndpoint
import app.lectio.data.strength.remote.di.StrengthRemoteModule
import app.lectio.domain.strength.ClipDownload
import app.lectio.domain.strength.ClipsResult
import app.lectio.domain.strength.CompleteResult
import app.lectio.domain.strength.LiveState
import app.lectio.domain.strength.PcHello
import app.lectio.domain.strength.PcPairing
import app.lectio.domain.strength.UploadResult
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldBeIn
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import io.kotest.matchers.types.shouldBeInstanceOf
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import kotlinx.coroutines.flow.toList
import kotlinx.serialization.json.Json
import mockwebserver3.MockResponse
import mockwebserver3.SocketEffect

/**
 * El enlace contra un PC de mentira (MockWebServer) que contesta lo que contestaría el de verdad, con los cuerpos
 * copiados de los ejemplos del protocolo (`pc/fuerza/protocol/examples`; `protocol.md` §2): cómo se entiende cada
 * respuesta, qué lleva cada petición y la regla 7 antes de cada una (G802). El directo, en [OkHttpLiveChannelTest].
 *
 * **Lo que no cubre**: el PC de verdad. Que los dos lados digan lo mismo lo sostienen los ejemplos, que el lado de
 * Python compara con su servicio (`pc/fuerza/tests/test_examples.py`); un viaje entre la tableta y el servicio
 * arrancado no se prueba aquí, sino con la tableta delante.
 */
class OkHttpStrengthPcLinkTest : StringSpec({

    "hello con el token bueno: el servicio de Lectio, su versión y que el token vale (hello.json)" {
        withPc { pc ->
            pc.enqueue(reply(200, exampleText("hello.json")))

            val hello = testLink().hello(pc.endpoint, TOKEN)

            hello shouldBe PcHello.Lectio(protocol = 1, version = EXAMPLE_VERSION, authorized = true)
            val request = pc.nextRequest()
            request.method shouldBe "GET"
            request.url.encodedPath shouldBe "/v1/hello"
            request.headers["Authorization"] shouldBe "Bearer $TOKEN"
        }
    }

    "hello sin token no lleva Authorization, y el PC dice que no está autorizado (hello-unauthorized.json)" {
        withPc { pc ->
            pc.enqueue(reply(200, exampleText("hello-unauthorized.json")))

            val hello = testLink().hello(pc.endpoint, token = null)

            hello shouldBe PcHello.Lectio(protocol = 1, version = EXAMPLE_VERSION, authorized = false)
            pc.nextRequest().headers["Authorization"].shouldBeNull()
        }
    }

    "un token que no puede ir en una cabecera no se manda, y el PC contesta como a uno que no vale" {
        withPc { pc ->
            pc.enqueue(reply(200, exampleText("hello-unauthorized.json")))

            val hello = testLink().hello(pc.endpoint, "contraseña con eñe")

            withClue("OkHttp lanzaría con un carácter que no es ASCII; el token del PC no puede tenerlo") {
                hello shouldBe PcHello.Lectio(protocol = 1, version = EXAMPLE_VERSION, authorized = false)
            }
            pc.nextRequest().headers["Authorization"].shouldBeNull()
        }
    }

    // Cambia con la revisión de la fase (L4-3): era NotLocal, que es lo que la tableta decide de la dirección de
    // destino sin abrir nada, y cuya frase —«esa dirección no es de tu red local»— es falsa de una dirección de la red
    // local que el PC rechaza por la red de origen. Se arregla en el PC, y la pantalla lo tiene que poder decir.
    "un 403 forbidden es el servicio, que no admite la red de la tableta: NetworkRejected y no NotLocal (L4-3)" {
        withPc { pc ->
            pc.enqueue(reply(403, exampleText("forbidden.json")))

            testLink().hello(pc.endpoint, TOKEN) shouldBe PcHello.NetworkRejected
        }
    }

    "el modo de prueba lo dice con replay: true (hello-replay.json); el de verdad no lo trae, o a false (L4-2)" {
        withPc { pc ->
            val link = testLink()
            pc.enqueue(reply(200, exampleText("hello-replay.json")))
            withClue("el de pega, con su token: el ejemplo que escribe el lado del PC") {
                link.hello(pc.endpoint, TOKEN) shouldBe
                    PcHello.Lectio(protocol = 1, version = EXAMPLE_VERSION, authorized = true, replay = true)
            }
            pc.enqueue(reply(200, exampleWith("hello.json", "replay" to "true")))
            withClue("el mismo campo sobre el hello de verdad: lo dice el campo, y no otra cosa del ejemplo") {
                link.hello(pc.endpoint, TOKEN) shouldBe
                    PcHello.Lectio(protocol = 1, version = EXAMPLE_VERSION, authorized = true, replay = true)
            }
            listOf(
                "sin el campo" to exampleText("hello.json"),
                "a false" to exampleWith("hello.json", "replay" to "false"),
                "a null" to exampleWith("hello.json", "replay" to "null"),
            ).forEach { (what, body) ->
                pc.enqueue(reply(200, body))
                withClue("$what: el de verdad") {
                    link.hello(pc.endpoint, TOKEN) shouldBe
                        PcHello.Lectio(protocol = 1, version = EXAMPLE_VERSION, authorized = true, replay = false)
                }
            }
            pc.enqueue(reply(200, exampleWith("hello.json", "replay" to "1")))
            withClue("un replay que no es un booleano no es la v1: ni el de verdad ni el de pega, y no se le habla") {
                link.hello(pc.endpoint, TOKEN) shouldBe PcHello.NotLectio
            }
        }
    }

    "lo que no contesta como el servicio de Lectio de la v1 es NotLectio (protocol.md §2.2)" {
        val answers = listOf(
            "otro servicio" to reply(200, """{"service": "ollama", "protocol": 1, "version": "0.12.0"}"""),
            "un texto que no es JSON" to reply(200, "Ollama is running"),
            "un JSON que no es un objeto" to reply(200, """["lectio-fuerza"]"""),
            "la v1 sin authorized" to reply(200, """{"service": "lectio-fuerza", "protocol": 1, "version": "0.1.0"}"""),
            "un protocolo que no es un número" to reply(200, """{"service": "lectio-fuerza", "protocol": "uno"}"""),
            "un 404" to reply(404, """{"error": "not_found"}"""),
            "un 401, que hello no da nunca" to reply(401, exampleText("unauthorized.json")),
            "un 403 de otro servidor" to reply(403, "<html>Forbidden</html>"),
            "un 500" to reply(500, """{"error": "storage", "message": "disco lleno"}"""),
        )
        withPc { pc ->
            val link = testLink()
            answers.forEach { (what, answer) ->
                pc.enqueue(answer)
                withClue(what) { link.hello(pc.endpoint, TOKEN) shouldBe PcHello.NotLectio }
            }
        }
    }

    "otra versión del protocolo es el servicio de Lectio aunque no traiga lo de la v1: PcStatus dirá que es otra" {
        withPc { pc ->
            pc.enqueue(reply(200, """{"service": "lectio-fuerza", "protocol": 2}"""))

            val hello = testLink().hello(pc.endpoint, TOKEN)

            hello shouldBe PcHello.Lectio(protocol = 2, version = "", authorized = false)
        }
    }

    "un PC que no contesta es Unreachable: apagado, o que corta la conexión sin responder" {
        val off = RemoteEndpoint(RemoteEndpoint.HTTP, LOOPBACK, closedPort())
        testLink().hello(off, TOKEN) shouldBe PcHello.Unreachable

        withPc { pc ->
            // Tres: OkHttp puede reintentar una vez una conexión que se cae.
            repeat(3) { pc.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.ShutdownConnection).build()) }

            testLink().hello(pc.endpoint, TOKEN) shouldBe PcHello.Unreachable
        }
    }

    "una dirección que no es http de la red local no abre nada, ni con el PC escuchando al lado (G802)" {
        withPc { pc ->
            val https = RemoteEndpoint(RemoteEndpoint.HTTPS, LOOPBACK, pc.port)
            val pairing = PcPairing(https, TOKEN)
            val link = testLink()

            link.hello(https, TOKEN) shouldBe PcHello.NotLocal
            link.uploadedBytes(pairing, SAMPLE_ID).shouldBeNull()
            link.upload(pairing, SAMPLE_ID, 0, exampleBytes("sample.lfz")) shouldBe UploadResult.Failed("not_local")
            link.complete(pairing, SAMPLE_ID, 495, SAMPLE_SHA256) shouldBe CompleteResult.Failed("not_local")
            val refused = link.openLive(pairing, SAMPLE_ID)
            refused.state.value shouldBe LiveState.Failed("not_local", storageFull = false)
            withClue("sus eventos, ninguno, y acabados") { refused.events.toList().shouldBeEmpty() }
            withClue("los clips y el borrado de la grabación (capa E, G826), tampoco") {
                link.cutClips(pairing, SAMPLE_ID, emptyList()) shouldBe ClipsResult.Failed("not_local")
                link.downloadClip(pairing, SAMPLE_ID, "20261016_200000-serie-01.mp4", SAMPLE_SHA256) shouldBe
                    ClipDownload.Unreachable
                link.deleteRecording(pairing, SAMPLE_ID) shouldBe false
            }

            withClue("https es cifrado, pero no es el servicio de la fuerza: no se le pide nada") {
                pc.requestCount shouldBe 0
            }
        }
        withClue("http a una IP pública: NotLocal sin intentar conectar, que daría Unreachable") {
            val public = RemoteEndpoint(RemoteEndpoint.HTTP, "203.0.113.7", 11_435)
            testLink().hello(public, TOKEN) shouldBe PcHello.NotLocal
        }
    }

    "GET …/upload dice lo que tiene el PC, con el token (upload-status.json)" {
        withPc { pc ->
            pc.enqueue(reply(200, exampleText("upload-status.json")))

            val received = testLink().uploadedBytes(pc.pairing(), SAMPLE_ID)

            received shouldBe 67_108_864L
            val request = pc.nextRequest()
            request.method shouldBe "GET"
            request.url.encodedPath shouldBe "/v1/sessions/$SAMPLE_ID/upload"
            request.headers["Authorization"] shouldBe "Bearer $TOKEN"
        }
    }

    "GET …/upload que no dice cuánto tiene el PC es null: otro estado, otro cuerpo o ningún PC" {
        withPc { pc ->
            val link = testLink()
            listOf(
                reply(401, exampleText("unauthorized.json")),
                reply(200, "{}"),
                reply(200, """{"received": -1}"""),
                reply(500, """{"error": "storage"}"""),
            ).forEach { answer ->
                pc.enqueue(answer)
                link.uploadedBytes(pc.pairing(), SAMPLE_ID).shouldBeNull()
            }
        }
        val off = PcPairing(RemoteEndpoint(RemoteEndpoint.HTTP, LOOPBACK, closedPort()), TOKEN)
        testLink().uploadedBytes(off, SAMPLE_ID).shouldBeNull()
    }

    "PUT …/upload?offset=N manda los bytes tal cual, con su tipo y el token, y lee lo que tiene ahora el PC" {
        withPc { pc ->
            val sample = exampleBytes("sample.lfz")
            pc.enqueue(reply(200, """{"received": 67109359}"""))

            val result = testLink().upload(pc.pairing(), SAMPLE_ID, offset = 67_108_864, bytes = sample)

            result shouldBe UploadResult.Received(67_109_359)
            val request = pc.nextRequest()
            request.method shouldBe "PUT"
            request.url.encodedPath shouldBe "/v1/sessions/$SAMPLE_ID/upload"
            request.url.queryParameter("offset") shouldBe "67108864"
            request.headers["Content-Type"] shouldBe "application/octet-stream"
            request.headers["Authorization"] shouldBe "Bearer $TOKEN"
            request.body.shouldNotBeNull().toByteArray().toList() shouldBe sample.toList()
        }
    }

    "un 409 dice lo que tiene el PC; lo demás es Failed, y nunca un éxito (protocol.md §2.3)" {
        withPc { pc ->
            val link = testLink()
            pc.enqueue(reply(409, exampleText("upload-status.json")))
            link.upload(pc.pairing(), SAMPLE_ID, 0, byteArrayOf(1)) shouldBe UploadResult.Conflict(67_108_864)

            listOf(
                reply(408, """{"error": "body_timeout", "received": 5}"""),
                reply(400, """{"error": "incomplete_body", "received": 5}"""),
                reply(500, """{"error": "storage", "message": "disco lleno"}"""),
                reply(401, exampleText("unauthorized.json")),
                reply(200, "{}"),
                reply(409, "{}"),
            ).forEach { answer ->
                pc.enqueue(answer)
                link.upload(pc.pairing(), SAMPLE_ID, 0, byteArrayOf(1)).shouldBeInstanceOf<UploadResult.Failed>()
            }
        }
    }

    "POST …/upload/complete manda el tamaño y el SHA-256 como complete.json, y su 200 es Ok" {
        withPc { pc ->
            pc.enqueue(reply(200, exampleText("complete-ok.json")))

            val result = testLink().complete(pc.pairing(), SAMPLE_ID, 495, SAMPLE_SHA256)

            result shouldBe CompleteResult.Ok
            val request = pc.nextRequest()
            request.method shouldBe "POST"
            request.url.encodedPath shouldBe "/v1/sessions/$SAMPLE_ID/upload/complete"
            request.headers["Content-Type"].shouldNotBeNull() shouldStartWith "application/json"
            request.headers["Authorization"] shouldBe "Bearer $TOKEN"
            Json.parseToJsonElement(request.body.shouldNotBeNull().utf8()) shouldBe exampleJson("complete.json")
        }
    }

    "un 422 mismatch es Mismatch; lo demás es Failed, también un 200 sin ok (protocol.md §2.3)" {
        withPc { pc ->
            val link = testLink()
            pc.enqueue(reply(422, exampleText("complete-mismatch.json")))
            link.complete(pc.pairing(), SAMPLE_ID, 495, SAMPLE_SHA256) shouldBe CompleteResult.Mismatch

            listOf(
                reply(200, """{"ok": false}"""),
                reply(200, "{}"),
                reply(422, "{}"),
                reply(400, """{"error": "bad_request"}"""),
                reply(500, """{"error": "storage"}"""),
            ).forEach { answer ->
                pc.enqueue(answer)
                link.complete(pc.pairing(), SAMPLE_ID, 495, SAMPLE_SHA256).shouldBeInstanceOf<CompleteResult.Failed>()
            }
        }
    }

    "subir a un PC apagado es Failed con un código fijo, nunca una excepción" {
        val off = PcPairing(RemoteEndpoint(RemoteEndpoint.HTTP, LOOPBACK, closedPort()), TOKEN)
        val link = testLink()
        // En Windows, un puerto cerrado de 127.0.0.1 tarda en rechazar: puede llegar antes el plazo de conectar.
        val codes = listOf("connection_refused", "timeout")

        val upload = link.upload(off, SAMPLE_ID, 0, byteArrayOf(1))
        val complete = link.complete(off, SAMPLE_ID, 495, SAMPLE_SHA256)

        upload.shouldBeInstanceOf<UploadResult.Failed>().reason shouldBeIn codes
        complete.shouldBeInstanceOf<CompleteResult.Failed>().reason shouldBeIn codes
    }

    "el cliente es el del contrato: sin proxy, sin redirecciones, sus plazos y nada comprimido (§4.2)" {
        val link = StrengthRemoteModule.strengthPcLink(testClipsDirectory()).shouldBeInstanceOf<OkHttpStrengthPcLink>()

        listOf(link.client, link.completeClient, link.uploadClient, link.clipsClient).forEach { client ->
            client.proxy shouldBe Proxy.NO_PROXY
            client.followRedirects shouldBe false
            client.followSslRedirects shouldBe false
            client.connectTimeoutMillis shouldBe 3_000
            client.pingIntervalMillis shouldBe 10_000
            client.minWebSocketMessageToCompress shouldBe Long.MAX_VALUE
            withClue("un solo cliente: todos comparten la reserva de conexiones y los hilos") {
                (client.connectionPool === link.client.connectionPool) shouldBe true
                (client.dispatcher === link.client.dispatcher) shouldBe true
            }
        }
        link.client.readTimeoutMillis shouldBe 15_000
        link.uploadClient.readTimeoutMillis shouldBe 15_000
        withClue("complete y el corte de los clips esperan a que el PC lea la grabación entera") {
            link.completeClient.readTimeoutMillis shouldBe 300_000
            link.clipsClient.readTimeoutMillis shouldBe 300_000
        }
        withClue("el PUT y el corte no los repite OkHttp por su cuenta; hello y las preguntas, sí") {
            link.uploadClient.retryOnConnectionFailure shouldBe false
            link.clipsClient.retryOnConnectionFailure shouldBe false
            link.client.retryOnConnectionFailure shouldBe true
        }
    }

    "un 408 no lo repite OkHttp: el trozo no se vuelve a mandar y la subida lo ve como un fallo (§2.3)" {
        withPc { pc ->
            pc.enqueue(reply(408, """{"error": "body_timeout", "received": 5}"""))
            pc.enqueue(reply(409, """{"received": 5}"""))

            val result = testLink().upload(pc.pairing(), SAMPLE_ID, 0, exampleBytes("sample.lfz"))

            result shouldBe UploadResult.Failed("http_408")
            withClue("OkHttp, de fábrica, repite una petición que recibe un 408") { pc.requestCount shouldBe 1 }
        }
    }

    "no pasa por el proxy del sistema aunque lo haya: el socket va al PC comprobado (regla 7)" {
        withPc { proxy ->
            withPc { pc ->
                proxy.enqueue(reply(200, exampleText("hello.json")))
                pc.enqueue(reply(200, exampleText("hello.json")))
                val previous = ProxySelector.getDefault()
                ProxySelector.setDefault(everythingThrough(proxy.port))
                val hello = try {
                    // Creado con el proxy ya puesto: OkHttp lee el del sistema al construir el cliente.
                    testLink().hello(pc.endpoint, TOKEN)
                } finally {
                    ProxySelector.setDefault(previous)
                }

                hello shouldBe PcHello.Lectio(protocol = 1, version = EXAMPLE_VERSION, authorized = true)
                proxy.requestCount shouldBe 0
                pc.requestCount shouldBe 1
            }
        }
    }

    "una redirección no se sigue: vuelve tal cual, no es del protocolo y no se pide nada más" {
        withPc { pc ->
            pc.enqueue(MockResponse.Builder().code(302).addHeader("Location", "/v1/otra").build())
            pc.enqueue(reply(200, exampleText("hello.json")))

            testLink().hello(pc.endpoint, TOKEN) shouldBe PcHello.NotLectio

            pc.requestCount shouldBe 1
        }
        withPc { pc ->
            pc.enqueue(MockResponse.Builder().code(307).addHeader("Location", "/v1/otra").build())
            pc.enqueue(reply(200, """{"received": 1}"""))

            val result = testLink().upload(pc.pairing(), SAMPLE_ID, 0, byteArrayOf(1))

            result shouldBe UploadResult.Failed("http_307")
            pc.requestCount shouldBe 1
        }
    }
})

/** Un selector de proxy que manda todo, también la red local, al proxy de mentira de [port]. */
private fun everythingThrough(port: Int): ProxySelector = object : ProxySelector() {
    override fun select(uri: URI?): List<Proxy> = listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress(LOOPBACK, port)))

    override fun connectFailed(
        uri: URI?,
        address: SocketAddress?,
        e: IOException?,
    ) = Unit
}

/**
 * La versión del servicio que llevan los ejemplos del `hello` (`SERVICE_VERSION` de
 * `pc/fuerza/protocol/examples/generar.py`, que el test de ejemplos del servicio compara con la versión de verdad): se
 * lee del ejemplo para que subir la versión no obligue a tocar esto.
 */
private val EXAMPLE_VERSION: String = Regex(""""version":\s*"([^"]+)"""")
    .find(exampleText("hello.json"))
    ?.groupValues
    ?.get(1)
    ?: error("hello.json sin versión")
