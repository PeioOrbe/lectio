package app.lectio.data.strength.remote

import app.lectio.core.model.RemoteEndpoint
import app.lectio.domain.strength.ClipDownload
import app.lectio.domain.strength.ClipRequest
import app.lectio.domain.strength.ClipsResult
import app.lectio.domain.strength.CutClip
import app.lectio.domain.strength.PcPairing
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import io.kotest.matchers.types.shouldBeInstanceOf
import java.io.File
import java.security.MessageDigest
import kotlin.random.Random
import kotlinx.serialization.json.Json
import mockwebserver3.MockResponse
import mockwebserver3.SocketEffect
import okio.Buffer

/**
 * Los clips y el borrado de la grabación contra el PC de mentira (`protocol.md` §2.4; capa E, G822 y G826), con los
 * cuerpos de los ejemplos del protocolo: qué lleva el corte y cómo se entiende su respuesta —`no_recording` solo con su
 * cuerpo, y nada que no sea del protocolo como un éxito—, que va con su cliente sin reintentos, que un clip se guarda
 * en flujo y comprobado, y que lo que no es el clip no deja ningún fichero. La regla 7 de estas rutas, con las demás,
 * en [OkHttpStrengthPcLinkTest].
 */
class OkHttpClipsTest : StringSpec({

    "POST …/clips manda los pedidos como clips.json, con el token, y entiende clips-cut.json" {
        withPc { pc ->
            pc.enqueue(reply(200, exampleText("clips-cut.json")))

            val result = testLink().cutClips(pc.pairing(), SAMPLE_ID, SAMPLE_REQUESTS)

            result shouldBe ClipsResult.Cut(
                clips = listOf(CutClip(FIRST_SET, SAMPLE_CLIP, 19_604_211, SAMPLE_CLIP_SHA256)),
                missing = listOf(SECOND_SET),
            )
            val request = pc.nextRequest()
            request.method shouldBe "POST"
            request.url.encodedPath shouldBe "/v1/sessions/$SAMPLE_ID/clips"
            request.headers["Content-Type"].shouldNotBeNull() shouldStartWith "application/json"
            request.headers["Authorization"] shouldBe "Bearer $TOKEN"
            Json.parseToJsonElement(request.body.shouldNotBeNull().utf8()) shouldBe exampleJson("clips.json")
        }
    }

    "un 404 es NoRecording solo con su cuerpo (no-recording.json); lo demás es Failed, y nunca un clip" {
        val cut = """{"setId": "$FIRST_SET", "name": "$SAMPLE_CLIP", "bytes": 5, "sha256": "$SAMPLE_CLIP_SHA256"}"""
        val missing = """{"setId": "$SECOND_SET", "missing": true}"""
        val answers = listOf(
            "un 404 de un PC sin la ruta" to reply(404, """{"error": "not_found"}"""),
            "un 500 sin PyAV" to reply(500, """{"error": "clips_unavailable", "message": "sin PyAV"}"""),
            "un 400" to reply(400, """{"error": "bad_request"}"""),
            "un 401" to reply(401, exampleText("unauthorized.json")),
            "un 200 sin clips" to reply(200, "{}"),
            "uno de menos" to clipsReply(cut),
            "en otro orden" to clipsReply(missing, cut),
            "un nombre que no es de un clip" to clipsReply(cut.replace(SAMPLE_CLIP, "../x.mp4"), missing),
            "un SHA-256 corto" to clipsReply(cut.replace(SAMPLE_CLIP_SHA256, "6794f958"), missing),
            "un tamaño negativo" to clipsReply(cut.replace("\"bytes\": 5", "\"bytes\": -5"), missing),
            "ni cortado ni missing" to clipsReply("""{"setId": "$FIRST_SET"}""", missing),
        )
        withPc { pc ->
            val link = testLink()
            pc.enqueue(reply(404, exampleText("no-recording.json")))
            link.cutClips(pc.pairing(), SAMPLE_ID, SAMPLE_REQUESTS) shouldBe ClipsResult.NoRecording

            answers.forEach { (what, answer) ->
                pc.enqueue(answer)
                withClue(what) {
                    link.cutClips(pc.pairing(), SAMPLE_ID, SAMPLE_REQUESTS).shouldBeInstanceOf<ClipsResult.Failed>()
                }
            }
            withClue("uno que trae missing es missing aunque traiga lo demás: ante la duda, no se borra nada") {
                pc.enqueue(clipsReply(cut.replace("}", ", \"missing\": true}"), missing))
                link.cutClips(pc.pairing(), SAMPLE_ID, SAMPLE_REQUESTS) shouldBe
                    ClipsResult.Cut(clips = emptyList(), missing = listOf(FIRST_SET, SECOND_SET))
            }
        }
    }

    "el corte no lo repite OkHttp: un 408 es Failed y llega una sola petición; un PC apagado, Failed con su código" {
        withPc { pc ->
            pc.enqueue(reply(408, """{"error": "body_timeout"}"""))
            pc.enqueue(reply(200, exampleText("clips-cut.json")))

            testLink().cutClips(pc.pairing(), SAMPLE_ID, SAMPLE_REQUESTS) shouldBe ClipsResult.Failed("http_408")

            pc.requestCount shouldBe 1
        }
        val off = PcPairing(RemoteEndpoint(RemoteEndpoint.HTTP, LOOPBACK, closedPort()), TOKEN)
        val failed = testLink().cutClips(off, SAMPLE_ID, SAMPLE_REQUESTS).shouldBeInstanceOf<ClipsResult.Failed>()
        withClue("en Windows, un puerto cerrado de 127.0.0.1 puede tardar más que el plazo de conectar") {
            (failed.reason == "connection_refused" || failed.reason == "timeout") shouldBe true
        }
    }

    "GET …/clips/{name} guarda el clip en flujo en un fichero nuevo de la caché, comprobado con su SHA-256" {
        val clip = Random(7).nextBytes(200_000)
        withClipsDirectory { directory ->
            withPc { pc ->
                pc.enqueue(mp4(clip))
                pc.enqueue(mp4(clip))
                val link = testLink(directory)

                val saved = link.downloadClip(pc.pairing(), SAMPLE_ID, SAMPLE_CLIP, sha256Hex(clip))

                val file = saved.shouldBeInstanceOf<ClipDownload.Saved>().file
                file.parentFile shouldBe directory
                withClue("el clip entero, byte a byte") { file.readBytes().contentEquals(clip) shouldBe true }
                val request = pc.nextRequest()
                request.method shouldBe "GET"
                request.url.encodedPath shouldBe "/v1/sessions/$SAMPLE_ID/clips/$SAMPLE_CLIP"
                request.headers["Authorization"] shouldBe "Bearer $TOKEN"
                withClue("el SHA-256 guardado se compara sin mirar mayúsculas, y cada descarga va a su fichero") {
                    val again = link.downloadClip(pc.pairing(), SAMPLE_ID, SAMPLE_CLIP, sha256Hex(clip).uppercase())
                    (again.shouldBeInstanceOf<ClipDownload.Saved>().file == file) shouldBe false
                }
            }
        }
    }

    "el primer clip que se guarda en un proceso borra los que dejó otro; los siguientes no tocan nada" {
        val clip = Random(17).nextBytes(3_000)
        withClipsDirectory { directory ->
            withPc { pc ->
                val leftover = File(directory, "clip-123.mp4").apply { writeBytes(byteArrayOf(1)) }
                val unrelated = File(directory, "otra-cosa.txt").apply { writeBytes(byteArrayOf(2)) }
                val link = testLink(directory)
                pc.enqueue(reply(404, """{"error": "not_found"}"""))
                withClue("sin guardar ninguno, no se borra nada") {
                    link.downloadClip(pc.pairing(), SAMPLE_ID, SAMPLE_CLIP, sha256Hex(clip)) shouldBe
                        ClipDownload.NotOnPc
                    leftover.exists() shouldBe true
                }

                pc.enqueue(mp4(clip))
                val first = link.downloadClip(pc.pairing(), SAMPLE_ID, SAMPLE_CLIP, sha256Hex(clip))
                    .shouldBeInstanceOf<ClipDownload.Saved>().file

                withClue("el del proceso anterior, fuera; lo que no es un clip, se queda") {
                    leftover.exists() shouldBe false
                    unrelated.exists() shouldBe true
                }
                pc.enqueue(mp4(clip))
                link.downloadClip(pc.pairing(), SAMPLE_ID, SAMPLE_CLIP, sha256Hex(clip))
                    .shouldBeInstanceOf<ClipDownload.Saved>()
                withClue("el segundo no borra el primero, que puede estar enseñándose") {
                    first.exists() shouldBe true
                }
            }
        }
    }

    "un SHA-256 que no cuadra, o un clip que pasa del tope, es Corrupt y no deja ningún fichero" {
        val clip = Random(11).nextBytes(2_000)
        val exact = clip.copyOf(1_500)
        withClipsDirectory { directory ->
            withPc { pc ->
                val link = testLink(directory, maxClipBytes = 1_500)

                pc.enqueue(mp4(exact))
                withClue("otro SHA-256") {
                    link.downloadClip(pc.pairing(), SAMPLE_ID, SAMPLE_CLIP, SAMPLE_CLIP_SHA256) shouldBe
                        ClipDownload.Corrupt
                }
                pc.enqueue(mp4(clip))
                withClue("pasa del tope por su Content-Length, antes de escribir nada") {
                    link.downloadClip(pc.pairing(), SAMPLE_ID, SAMPLE_CLIP, sha256Hex(clip)) shouldBe
                        ClipDownload.Corrupt
                }
                pc.enqueue(MockResponse.Builder().code(200).chunkedBody(Buffer().write(clip), 256).build())
                withClue("pasa del tope por lo que llega, sin Content-Length") {
                    link.downloadClip(pc.pairing(), SAMPLE_ID, SAMPLE_CLIP, sha256Hex(clip)) shouldBe
                        ClipDownload.Corrupt
                }
                directory.listFiles().orEmpty().toList().shouldBeEmpty()

                pc.enqueue(mp4(exact))
                withClue("justo en el tope, sí") {
                    link.downloadClip(pc.pairing(), SAMPLE_ID, SAMPLE_CLIP, sha256Hex(exact))
                        .shouldBeInstanceOf<ClipDownload.Saved>()
                }
            }
        }
    }

    "un 404 y un 400 son NotOnPc, un 401 Unauthorized, y sin PC o con la red cortada a medias, Unreachable" {
        val clip = Random(13).nextBytes(4_000)
        withClipsDirectory { directory ->
            withPc { pc ->
                val link = testLink(directory)
                listOf(
                    reply(404, """{"error": "not_found"}""") to ClipDownload.NotOnPc,
                    reply(400, """{"error": "bad_request"}""") to ClipDownload.NotOnPc,
                    reply(401, exampleText("unauthorized.json")) to ClipDownload.Unauthorized,
                    reply(500, """{"error": "storage"}""") to ClipDownload.Unreachable,
                ).forEach { (answer, expected) ->
                    pc.enqueue(answer)
                    link.downloadClip(pc.pairing(), SAMPLE_ID, SAMPLE_CLIP, sha256Hex(clip)) shouldBe expected
                }

                // Anuncia el doble de lo que manda y corta: OkHttp lo ve como un final antes de tiempo.
                pc.enqueue(
                    MockResponse.Builder().code(200).body(Buffer().write(clip))
                        .setHeader("Content-Length", clip.size * 2)
                        .onResponseEnd(SocketEffect.ShutdownConnection)
                        .build(),
                )
                withClue("cortado a medias") {
                    link.downloadClip(pc.pairing(), SAMPLE_ID, SAMPLE_CLIP, sha256Hex(clip)) shouldBe
                        ClipDownload.Unreachable
                }
                directory.listFiles().orEmpty().toList().shouldBeEmpty()
            }
            val off = PcPairing(RemoteEndpoint(RemoteEndpoint.HTTP, LOOPBACK, closedPort()), TOKEN)
            testLink(directory).downloadClip(off, SAMPLE_ID, SAMPLE_CLIP, sha256Hex(clip)) shouldBe
                ClipDownload.Unreachable
        }
    }

    "DELETE …/recording es true con su 200 (recording-deleted.json), también con 0, y false con cualquier otra cosa" {
        withPc { pc ->
            val link = testLink()
            pc.enqueue(reply(200, exampleText("recording-deleted.json")))

            link.deleteRecording(pc.pairing(), SAMPLE_ID) shouldBe true

            val request = pc.nextRequest()
            request.method shouldBe "DELETE"
            request.url.encodedPath shouldBe "/v1/sessions/$SAMPLE_ID/recording"
            request.headers["Authorization"] shouldBe "Bearer $TOKEN"

            pc.enqueue(reply(200, """{"deleted": 0}"""))
            withClue("no había nada que borrar: tampoco está") {
                link.deleteRecording(pc.pairing(), SAMPLE_ID) shouldBe true
            }
            listOf(
                reply(500, """{"error": "storage", "message": "en uso"}"""),
                reply(200, "{}"),
                reply(200, """{"deleted": -1}"""),
                reply(404, """{"error": "not_found"}"""),
                reply(401, exampleText("unauthorized.json")),
            ).forEach { answer ->
                pc.enqueue(answer)
                link.deleteRecording(pc.pairing(), SAMPLE_ID) shouldBe false
            }
        }
        val off = PcPairing(RemoteEndpoint(RemoteEndpoint.HTTP, LOOPBACK, closedPort()), TOKEN)
        testLink().deleteRecording(off, SAMPLE_ID) shouldBe false
    }
})

// Lo que dicen `clips.json` y `clips-cut.json` (`protocol.md` §5.5): lo esperado, escrito aquí; lo que se compara con
// ello sale de los ficheros.

private const val FIRST_SET = "5d0c7a2e-1b3f-4c6d-8e9f-0a1b2c3d4e01"
private const val SECOND_SET = "5d0c7a2e-1b3f-4c6d-8e9f-0a1b2c3d4e02"
private const val SAMPLE_CLIP = "20261016_200000-serie-01.mp4"
private const val SAMPLE_CLIP_SHA256 = "6794f9581f94970acc9a7e0d2ea5ba5445e9887d2d0be359b62ef4d55e0e24cf"

/** Las dos series de `guion-dos-series.jsonl`, de su primera rep a su última. */
private val SAMPLE_REQUESTS = listOf(
    ClipRequest(FIRST_SET, orderIndex = 0, startMicros = 4_000_000, endMicros = 17_600_000),
    ClipRequest(SECOND_SET, orderIndex = 1, startMicros = 45_000_000, endMicros = 58_600_000),
)

/** Un `200` de `POST …/clips` con [entries] tal cual, en su lista. */
private fun clipsReply(vararg entries: String): MockResponse =
    reply(200, entries.joinToString(prefix = """{"clips": [""", postfix = "]}"))

/** Un `200` con [bytes] como MP4, con su `Content-Length`. */
private fun mp4(bytes: ByteArray): MockResponse =
    MockResponse.Builder().code(200).addHeader("Content-Type", "video/mp4").body(Buffer().write(bytes)).build()

private fun sha256Hex(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes)
    .joinToString(separator = "") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
