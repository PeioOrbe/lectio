package app.lectio.data.strength.remote

import app.lectio.core.model.RemoteEndpoint
import app.lectio.domain.strength.FilePassResult
import app.lectio.domain.strength.PcEvent
import app.lectio.domain.strength.PcPairing
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/**
 * La pasada del fichero contra el PC de mentira (`protocol.md` §2.5; capa C, contrato de la capa C1 §3.2), con los
 * cuerpos de los ejemplos del protocolo: cada `state` en su resultado, **los eventos con el traductor del directo** —en
 * su orden, uno que no se entiende como `Malformed` en su sitio—, `no_recording` solo con su cuerpo, un cuerpo que pasa
 * del tope como lo que no es del protocolo, y nada que no lo sea como un análisis acabado.
 */
class OkHttpAnalysisTest : StringSpec({

    "GET …/analysis con el token, y analysis-done.json es Done: su analizador y sus eventos, en su orden" {
        withPc { pc ->
            pc.enqueue(reply(200, exampleText("analysis-done.json")))

            val done = testLink().analysis(pc.pairing(), SAMPLE_ID).shouldBeInstanceOf<FilePassResult.Done>()

            val request = pc.nextRequest()
            request.method shouldBe "GET"
            request.url.encodedPath shouldBe "/v1/sessions/$SAMPLE_ID/analysis"
            request.headers["Authorization"] shouldBe "Bearer $TOKEN"
            val json = exampleJson("analysis-done.json").jsonObject
            val analyzer = json.getValue("analyzer").jsonObject
            done.analyzer shouldBe PcEvent.Analyzer(
                id = analyzer.getValue("id").jsonPrimitive.content,
                thresholdsHash = analyzer.getValue("thresholdsHash").jsonPrimitive.content,
            )
            val events = json.getValue("events").jsonArray
            withClue("uno por cada evento del ejemplo, con el traductor del directo y en su orden") {
                done.events shouldContainExactly events.map { checkNotNull(pcEventOf(it.toString())) }
            }
            withClue("el ejemplo es del protocolo: ningún evento malformado, y el último, el progress final") {
                done.events.map { it::class } shouldNotContain PcEvent.Malformed::class
                done.events.last().shouldBeInstanceOf<PcEvent.Progress>()
            }
        }
    }

    "analysis-running.json es Running con lo que lleva; queued, unavailable y failed, lo suyo" {
        withPc { pc ->
            val link = testLink()
            val running = exampleJson("analysis-running.json").jsonObject.getValue("analyzedUpToMicros")
            pc.enqueue(reply(200, exampleText("analysis-running.json")))
            link.analysis(pc.pairing(), SAMPLE_ID) shouldBe FilePassResult.Running(running.jsonPrimitive.long)

            listOf(
                """{"state": "queued"}""" to FilePassResult.Queued,
                """{"state": "unavailable"}""" to FilePassResult.Unavailable,
                """{"state": "failed", "reason": "no se decodifica"}""" to FilePassResult.Failed("no se decodifica"),
                """{"state": "queued", "nuevo": 1}""" to FilePassResult.Queued,
            ).forEach { (body, expected) ->
                pc.enqueue(reply(200, body))
                withClue(body) { link.analysis(pc.pairing(), SAMPLE_ID) shouldBe expected }
            }
        }
    }

    "un evento que no se entiende va en su sitio como Malformed; lo que no es del protocolo, entero, es Malformed" {
        val rep = exampleText("rep.json")
        val progress = exampleText("progress.json")
        val analyzer = """{"id": "fuerza-0.1+rtmpose-m", "thresholdsHash": "h"}"""
        fun done(vararg events: String) =
            """{"state": "done", "analyzer": $analyzer, "events": [${events.joinToString()}]}"""
        withPc { pc ->
            val link = testLink()
            val badRep = exampleWith("rep.json", "confidence" to "1.5")
            pc.enqueue(reply(200, done(rep, badRep, """{"type": "nuevo"}""", "7", progress)))
            val events = link.analysis(pc.pairing(), SAMPLE_ID).shouldBeInstanceOf<FilePassResult.Done>().events
            withClue("la rep buena; la de confianza 1,5, malformada; el type nuevo, fuera; un 7, malformado") {
                events.map { it::class } shouldContainExactly listOf(
                    PcEvent.Rep::class,
                    PcEvent.Malformed::class,
                    PcEvent.Malformed::class,
                    PcEvent.Progress::class,
                )
            }

            listOf(
                "otro state" to reply(200, """{"state": "acabado"}"""),
                "sin state" to reply(200, "{}"),
                "running sin lo que lleva" to reply(200, """{"state": "running"}"""),
                "running con decimales" to reply(200, """{"state": "running", "analyzedUpToMicros": 1.5}"""),
                "done sin analizador" to reply(200, """{"state": "done", "events": []}"""),
                "done con un analizador vacío" to reply(200, done().replace("fuerza-0.1+rtmpose-m", "")),
                "done sin eventos" to reply(200, """{"state": "done", "analyzer": $analyzer}"""),
                "un 404 de un PC sin la ruta" to reply(404, """{"error": "not_found"}"""),
                "un 500" to reply(500, """{"error": "storage"}"""),
                "algo que no es JSON" to reply(200, "<html>"),
                "un cuerpo de más de 2 MiB, que llega cortado" to
                    reply(200, done(*Array(MAX_ANALYSIS_BYTES.toInt() / rep.length + 1) { rep })),
            ).forEach { (what, answer) ->
                pc.enqueue(answer)
                withClue(what) { link.analysis(pc.pairing(), SAMPLE_ID) shouldBe FilePassResult.Malformed }
            }
            pc.enqueue(reply(404, exampleText("no-recording.json")))
            link.analysis(pc.pairing(), SAMPLE_ID) shouldBe FilePassResult.NoRecording
            pc.enqueue(reply(401, exampleText("unauthorized.json")))
            link.analysis(pc.pairing(), SAMPLE_ID) shouldBe FilePassResult.Unauthorized
        }
    }

    "con una dirección que no es http de la red local no se abre nada, y un PC apagado no responde" {
        withPc { pc ->
            val https = PcPairing(RemoteEndpoint(RemoteEndpoint.HTTPS, LOOPBACK, pc.port), TOKEN)
            testLink().analysis(https, SAMPLE_ID) shouldBe FilePassResult.Unreachable
            pc.requestCount shouldBe 0
        }
        val off = PcPairing(RemoteEndpoint(RemoteEndpoint.HTTP, LOOPBACK, closedPort()), TOKEN)
        testLink().analysis(off, SAMPLE_ID) shouldBe FilePassResult.Unreachable
    }
})
