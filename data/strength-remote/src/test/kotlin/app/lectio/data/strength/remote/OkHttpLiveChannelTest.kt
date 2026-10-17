package app.lectio.data.strength.remote

import app.lectio.core.model.RemoteEndpoint
import app.lectio.domain.strength.LiveAck
import app.lectio.domain.strength.LiveState
import app.lectio.domain.strength.PcEvent
import app.lectio.domain.strength.PcPairing
import app.lectio.engine.strength.RepObservation
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import okhttp3.WebSocket

/**
 * El directo de verdad (`protocol.md` §3; contrato de la capa B, §3.1 y §4.2), contra el WebSocket de un PC de mentira
 * que contesta con los mensajes de `pc/fuerza/protocol/examples`: lo que sale —la cabecera y cada registro, cada uno
 * en su mensaje binario y byte a byte; `gap` y `stop` con los campos exactos—, lo que se entiende —los `ack`, los
 * `error`, lo que se ignora— y los estados del canal, también cuando el PC cierra, cuando no contesta y cuando la
 * tableta cancela. Desde la capa D (G759), los eventos del detector por `events`: en orden, sin perder ninguno aunque
 * nadie lea, con el ack final detrás de todo y ya dentro cuando `stop` lo devuelve, y acabados con la conexión.
 *
 * **Lo que no cubre**: qué se manda y cuándo, que es de `LiveSender` y `LiveRecording` (`:domain`, con sus pruebas), ni
 * el ping sin respuesta, que tarda dos intervalos de 10 s y es de OkHttp: [OkHttpStrengthPcLinkTest] solo comprueba
 * que está puesto. Tampoco el plazo de 15 s de una apertura que no contesta: aquí se corta con `cancel`. Qué dice cada
 * evento, campo a campo, lo prueba [PcEventsTest].
 */
class OkHttpLiveChannelTest : StringSpec({

    "abre el WebSocket de la sesión con el token y pasa a Open, con la cola vacía" {
        withLivePc { live ->
            val channel = live.open()

            channel.awaitOpen()

            channel.queuedBytes() shouldBe 0L
            val handshake = live.server.nextRequest()
            handshake.method shouldBe "GET"
            handshake.url.encodedPath shouldBe "/v1/sessions/$SAMPLE_ID/live"
            handshake.headers["Authorization"] shouldBe "Bearer $TOKEN"
            handshake.headers["Upgrade"] shouldBe "websocket"
        }
    }

    "la cabecera y cada registro llegan al PC en un mensaje binario cada uno, byte a byte: sample.lfz entero (§3.2)" {
        withLivePc { live ->
            val channel = live.open()
            channel.awaitOpen()
            val parts = sampleParts()

            parts.forEach { part -> channel.send(part) shouldBe true }

            val arrived = parts.map { live.pc.nextBinary() }
            withClue("la cabecera (215 bytes) y los cuatro registros de protocol.md §5.1, uno por mensaje") {
                arrived.map { it.size } shouldBe listOf(215, 34, 55, 39, 39)
            }
            arrived.flatMap { it.toList() } shouldBe exampleBytes("sample.lfz").toList()
        }
    }

    "gap y stop salen como texto, con los campos exactos de gap.json y stop.json (§3.2)" {
        withLivePc { live ->
            val channel = live.open()
            channel.awaitOpen()

            channel.sendGap(afterPtsMicros = 33_333)
            Json.parseToJsonElement(live.pc.nextText()) shouldBe exampleJson("gap.json")

            // Este PC no contesta al stop: aquí solo importa lo que sale.
            channel.stop(recordedDurationMicros = 66_667, records = 4, bytes = 382, timeoutMillis = 100).shouldBeNull()
            Json.parseToJsonElement(live.pc.nextText()) shouldBe exampleJson("stop.json")
        }
    }

    "stop sin ningún fotograma manda recordedDurationMicros a null, no le falta el campo (§3.2)" {
        withLivePc { live ->
            val channel = live.open()
            channel.awaitOpen()

            channel.stop(recordedDurationMicros = null, records = 1, bytes = 249, timeoutMillis = 100).shouldBeNull()

            val stop = Json.parseToJsonElement(live.pc.nextText()).jsonObject
            stop.keys shouldBe setOf("type", "recordedDurationMicros", "records", "bytes")
            stop["recordedDurationMicros"] shouldBe JsonNull
        }
    }

    "los ack se leen como dicen ack.json y ack-final.json, y stop devuelve el final (§3.4)" {
        val finalAckOnStop = { pc: WebSocket, text: String ->
            if (typeOf(text) == "stop") {
                pc.send(exampleText("ack-final.json"))
                pc.close(1000, null)
            }
        }
        withLivePc(onText = finalAckOnStop) { live ->
            val channel = live.open()
            channel.awaitOpen()

            val periodic = coroutineScope {
                val first = async(start = CoroutineStart.UNDISPATCHED) { channel.acks.first() }
                live.pc.socket().send(exampleText("ack.json"))
                withTimeout(WAIT_MILLIS) { first.await() }
            }
            periodic shouldBe LiveAck(records = 3, bytes = 343, lastPtsMicros = 33_333, sha256 = null, final = false)

            val last = channel.stop(recordedDurationMicros = 66_667, records = 4, bytes = 382, WAIT_MILLIS)

            last shouldBe FINAL_ACK
            withClue("tras el ack final el PC cierra con 1000 (§3.3), y la tableta le contesta") {
                channel.awaitState { it is LiveState.Closed } shouldBe LiveState.Closed(1000, "")
                live.pc.tabletCloseCode() shouldBe 1000
            }
            withClue("un PC que no analiza solo deja en events el ack final: los periódicos no son eventos") {
                withTimeout(WAIT_MILLIS) { channel.events.toList() } shouldBe listOf(PcEvent.FinalAck(FINAL_ACK))
            }
        }
    }

    "lo que cuenta el PC llega a events en orden y entero aunque nadie lo lea, y events se acaba al cerrar (G759)" {
        withLivePc { live ->
            val channel = live.open()
            channel.awaitOpen()
            val pc = live.pc.socket()
            val expected = mutableListOf<PcEvent>()

            // Un guion largo, para que un desorden se viera: el analizador, una lectura y cien reps, con un progress
            // cada diez; entre medias, lo que no es un evento —acks periódicos, un type desconocido— y una rep que no
            // se entiende, que sí lo es y va en su sitio.
            fun say(
                text: String,
                event: PcEvent?,
            ) {
                pc.send(text)
                event?.let { expected += it }
            }

            say(exampleText("analyzer.json"), SAMPLE_ANALYZER)
            say(exampleText("load.json"), PcEvent.Load(SAMPLE_LOAD))
            repeat(REPS) { k ->
                val rep = repFrom(FIRST_REP_MICROS + REP_EVERY_MICROS * k)
                say(textOf(rep), PcEvent.Rep(rep))
                if (k % PROGRESS_EVERY == PROGRESS_EVERY - 1) {
                    val promise = rep.endMicros
                    say(exampleWith("progress.json", "analyzedUpToMicros" to "$promise"), PcEvent.Progress(promise))
                    say(exampleText("ack.json"), null)
                }
                if (k == REPS / 2) {
                    say("""{"type": "detector", "reps": 3}""", null)
                    say(exampleWith("rep.json", "confidence" to "1.5"), PcEvent.Malformed("rep"))
                }
            }
            pc.close(1000, null)

            withClue("nadie ha leído nada mientras llegaba: se lee cuando la conexión ya se acabó") {
                channel.awaitState { it is LiveState.Closed } shouldBe LiveState.Closed(1000, "")
            }
            withTimeout(WAIT_MILLIS) { channel.events.toList() } shouldBe expected
        }
    }

    "el ack final entra en events detrás de lo anterior, y ya está ahí cuando stop lo devuelve (G759)" {
        val analyzesAndStops = { pc: WebSocket, text: String ->
            if (typeOf(text) == "stop") {
                // Lo que tenía a medio analizar y el progress final, antes del ack final (protocol.md §3.3).
                pc.send(exampleText("rep.json"))
                pc.send(exampleText("progress.json"))
                pc.send(exampleText("ack-final.json"))
                pc.close(1000, null)
            }
        }
        withLivePc(onText = analyzesAndStops) { live ->
            val channel = live.open()
            channel.awaitOpen()
            live.pc.socket().send(exampleText("analyzer.json"))

            // Quien espera a stop sigue en el hilo de OkHttp, dentro del mismo `complete` que lo suelta (Unconfined),
            // y cancela el canal en el acto: si el ack final entrara en events después de soltar a stop, no entraría.
            val last = withContext(Dispatchers.Unconfined) {
                channel.stop(recordedDurationMicros = 66_667, records = 4, bytes = 382, WAIT_MILLIS)
                    .also { channel.cancel() }
            }

            last shouldBe FINAL_ACK
            withTimeout(WAIT_MILLIS) { channel.events.toList() } shouldBe listOf(
                SAMPLE_ANALYZER,
                PcEvent.Rep(SAMPLE_REP),
                PcEvent.Progress(SAMPLE_PROGRESS_MICROS),
                PcEvent.FinalAck(FINAL_ACK),
            )
        }
    }

    "un error del PC acaba events, con lo que llegó antes ya dentro y sin ack final" {
        withLivePc { live ->
            val channel = live.open()
            channel.awaitOpen()
            val pc = live.pc.socket()

            pc.send(exampleText("analyzer.json"))
            pc.send(exampleText("rep.json"))
            pc.send(exampleText("error-storage.json"))
            pc.close(1011, "storage")

            val events = withTimeout(WAIT_MILLIS) { channel.events.toList() }

            events shouldBe listOf(SAMPLE_ANALYZER, PcEvent.Rep(SAMPLE_REP))
            channel.state.value shouldBe LiveState.Failed("storage", storageFull = true)
            channel.stop(recordedDurationMicros = null, records = 0, bytes = 0, timeoutMillis = 60_000).shouldBeNull()
        }
    }

    "un type desconocido, un texto que no es JSON y un ack roto se ignoran, y el canal sigue abierto (§3.4)" {
        withLivePc { live ->
            val channel = live.open()
            channel.awaitOpen()

            coroutineScope {
                val first = async(start = CoroutineStart.UNDISPATCHED) { channel.acks.first() }
                val pc = live.pc.socket()
                pc.send("""{"type": "detector", "reps": 3}""")
                pc.send("esto no es JSON")
                pc.send("""{"no_type": "ack"}""")
                pc.send("""{"type": "ack", "records": "muchos", "bytes": 1}""")
                pc.send(exampleText("ack.json"))
                withTimeout(WAIT_MILLIS) { first.await() }.records shouldBe 3L
            }

            channel.state.value shouldBe LiveState.Open
            channel.send(sampleParts().first()) shouldBe true
        }
    }

    "error storage deja el canal en Failed con storageFull, y no deja de estarlo cuando el PC cierra (§3.4)" {
        withLivePc { live ->
            val channel = live.open()
            channel.awaitOpen()
            val pc = live.pc.socket()

            pc.send(exampleText("error-storage.json"))
            pc.close(1011, "storage")

            channel.awaitState { it != LiveState.Open } shouldBe LiveState.Failed("storage", storageFull = true)
            withClue("la tableta contesta el cierre del PC, y el estado final no cambia") {
                live.pc.tabletCloseCode() shouldBe 1000
                channel.state.value shouldBe LiveState.Failed("storage", storageFull = true)
            }
            channel.send(sampleParts().first()) shouldBe false
        }
    }

    "los otros tres errores dejan el canal en Failed con su código y sin storageFull: se puede reconectar (§3.4)" {
        listOf(
            Triple("error.json", "bad_record", 1008),
            Triple("error-bad-header.json", "bad_header", 1008),
            Triple("error-replaced.json", "replaced", 1001),
        ).forEach { (example, code, closeCode) ->
            withLivePc { live ->
                val channel = live.open()
                channel.awaitOpen()
                val pc = live.pc.socket()

                pc.send(exampleText(example))
                pc.close(closeCode, code)

                withClue(example) {
                    channel.awaitState { it != LiveState.Open } shouldBe LiveState.Failed(code, storageFull = false)
                }
            }
        }
    }

    "un error con un código que no es del protocolo también es Failed, sin el texto del PC" {
        withLivePc { live ->
            val channel = live.open()
            channel.awaitOpen()

            live.pc.socket().send("""{"type": "error", "code": "otra cosa", "message": "un texto del PC"}""")

            channel.awaitState { it != LiveState.Open } shouldBe LiveState.Failed("error", storageFull = false)
        }
    }

    "stop espera el ack final hasta su plazo y, si no llega, devuelve null" {
        withLivePc { live ->
            val channel = live.open()
            channel.awaitOpen()
            val started = TimeSource.Monotonic.markNow()

            val last = channel.stop(recordedDurationMicros = 66_667, records = 4, bytes = 382, timeoutMillis = 300)

            last.shouldBeNull()
            val waited = started.elapsedNow()
            withClue("esperó $waited") { (waited >= 300.milliseconds && waited < 5.seconds) shouldBe true }
            channel.state.value shouldBe LiveState.Open
        }
    }

    "stop no espera todo el plazo si el canal se acaba sin ack final: un error del PC al cerrar su fichero" {
        val storageOnStop = { pc: WebSocket, text: String ->
            if (typeOf(text) == "stop") {
                pc.send(exampleText("error-storage.json"))
                pc.close(1011, "storage")
            }
        }
        withLivePc(onText = storageOnStop) { live ->
            val channel = live.open()
            channel.awaitOpen()
            val started = TimeSource.Monotonic.markNow()

            val last = channel.stop(recordedDurationMicros = 66_667, records = 4, bytes = 382, timeoutMillis = 60_000)

            last.shouldBeNull()
            withClue("volvió en ${started.elapsedNow()}, no en el minuto del plazo") {
                (started.elapsedNow() < WAIT_MILLIS.milliseconds) shouldBe true
            }
            channel.state.value shouldBe LiveState.Failed("storage", storageFull = true)
        }
    }

    "si el PC cierra, el canal queda Closed con su código y su razón, y ya no manda nada" {
        withLivePc { live ->
            val channel = live.open()
            channel.awaitOpen()

            live.pc.socket().close(1001, "shutdown")

            channel.awaitState { it != LiveState.Open } shouldBe LiveState.Closed(1001, "shutdown")
            live.pc.tabletCloseCode() shouldBe 1000
            channel.send(sampleParts().first()) shouldBe false
            channel.sendGap(afterPtsMicros = 0)
            channel.stop(recordedDurationMicros = null, records = 0, bytes = 0, timeoutMillis = 60_000).shouldBeNull()
            live.pc.awaitEnd()
            live.pc.unread().shouldBeEmpty()
        }
    }

    "cancel cierra en el acto: Failed antes de que OkHttp diga nada, y lo de después no sale" {
        withLivePc { live ->
            val channel = live.open()
            channel.awaitOpen()

            channel.cancel()

            channel.state.value shouldBe LiveState.Failed("cancelled", storageFull = false)
            channel.send(sampleParts().first()) shouldBe false
            channel.sendGap(afterPtsMicros = 0)
            channel.stop(recordedDurationMicros = null, records = 0, bytes = 0, timeoutMillis = 60_000).shouldBeNull()
            live.pc.awaitEnd()
            live.pc.unread().shouldBeEmpty()
            channel.state.value shouldBe LiveState.Failed("cancelled", storageFull = false)
            withClue("events también se acaba en el acto") {
                withTimeout(WAIT_MILLIS) { channel.events.toList() }.shouldBeEmpty()
            }
        }
    }

    "un canal que todavía se abre no manda nada, y cancel lo deja en Failed en el acto (sale siempre de Connecting)" {
        // Un PC que acepta la conexión y no contesta nunca: la apertura se queda esperando su respuesta.
        ServerSocket(0, 1, InetAddress.getByName(LOOPBACK)).use { silent ->
            val pairing = PcPairing(RemoteEndpoint(RemoteEndpoint.HTTP, LOOPBACK, silent.localPort), TOKEN)
            val channel = OkHttpStrengthPcLink().openLive(pairing, SAMPLE_ID)

            channel.state.value shouldBe LiveState.Connecting
            channel.send(sampleParts().first()) shouldBe false

            channel.cancel()

            channel.state.value shouldBe LiveState.Failed("cancelled", storageFull = false)
        }
    }

    "un mensaje que llevaría la cola de OkHttp por encima de 16 MiB se rechaza aquí, y el WebSocket sigue abierto" {
        withLivePc { live ->
            val channel = live.open()
            channel.awaitOpen()

            withClue("OkHttp lo rechazaría cerrando el WebSocket con 1001: un corte que no ha pasado") {
                channel.send(ByteArray(16 * 1024 * 1024 + 1)) shouldBe false
            }

            channel.state.value shouldBe LiveState.Open
            val header = sampleParts().first()
            channel.send(header) shouldBe true
            live.pc.nextBinary().toList() shouldBe header.toList()
        }
    }

    "un PC que no abre el directo deja el canal en Failed: el estado de su respuesta, o la red" {
        withPc { pc ->
            pc.enqueue(reply(401, exampleText("unauthorized.json")))

            val channel = OkHttpStrengthPcLink().openLive(pc.pairing(), SAMPLE_ID)

            channel.awaitState { it != LiveState.Connecting } shouldBe LiveState.Failed("handshake_401", false)
            withClue("y sus events se acaban sin nada dentro") {
                withTimeout(WAIT_MILLIS) { channel.events.toList() }.shouldBeEmpty()
            }
        }
        val off = PcPairing(RemoteEndpoint(RemoteEndpoint.HTTP, LOOPBACK, closedPort()), TOKEN)
        val down = OkHttpStrengthPcLink().openLive(off, SAMPLE_ID)
        down.awaitState { it != LiveState.Connecting }.shouldBeInstanceOf<LiveState.Failed>().storageFull shouldBe false
        withTimeout(WAIT_MILLIS) { down.events.toList() }.shouldBeEmpty()
    }
})

/** El ack final de `ack-final.json` (`protocol.md` §5.3): los recuentos de `sample.lfz` y su SHA-256. */
private val FINAL_ACK = LiveAck(records = 4, bytes = 382, lastPtsMicros = 66_667, sha256 = SAMPLE_SHA256, final = true)

// El guion largo del orden: cien reps, una cada 3,5 s desde los 20 s, con un progress cada diez.
private const val REPS = 100
private const val FIRST_REP_MICROS = 20_000_000L
private const val REP_EVERY_MICROS = 3_500_000L
private const val PROGRESS_EVERY = 10

/** La sentadilla de `rep.json`, movida para empezar en [start]: el giro y el fin, a la misma distancia que allí. */
private fun repFrom(start: Long): RepObservation = SAMPLE_REP.copy(
    startMicros = start,
    turnMicros = start + SAMPLE_REP.turnMicros - SAMPLE_REP.startMicros,
    endMicros = start + SAMPLE_REP.endMicros - SAMPLE_REP.startMicros,
)

/** [rep] como la manda el PC: `rep.json` con sus tres instantes. */
private fun textOf(rep: RepObservation): String = exampleWith(
    "rep.json",
    "startMicros" to "${rep.startMicros}",
    "turnMicros" to "${rep.turnMicros}",
    "endMicros" to "${rep.endMicros}",
)
